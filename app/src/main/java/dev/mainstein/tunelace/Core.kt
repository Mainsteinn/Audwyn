package dev.mainstein.tunelace

import android.content.Context
import dev.mainstein.tunelace.audio.Bands
import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqEngine
import dev.mainstein.tunelace.audio.EqOutput
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.bt.HeadsetMonitor
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.data.AppState
import dev.mainstein.tunelace.data.AutoEqDb
import dev.mainstein.tunelace.data.BuiltinPresets
import dev.mainstein.tunelace.data.DeviceProfile
import dev.mainstein.tunelace.data.PresetKind
import dev.mainstein.tunelace.data.PresetRef
import dev.mainstein.tunelace.data.Store
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(FlowPreview::class)
/** Process-wide state shared by the UI, the service, the widget and the tiles. Created once in [TunelaceApp]. */
class Core private constructor(val context: Context) {
    val store = Store.get(context)
    val monitor = HeadsetMonitor(context)
    val engine = EqEngine()
    val batteryHistory = dev.mainstein.tunelace.data.BatteryHistory.get(context)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.w("Core", "Background task failed", e) })

    private val _db = MutableStateFlow<AutoEqDb?>(null)
    val db: StateFlow<AutoEqDb?> = _db.asStateFlow()

    private val appNoise = dev.mainstein.tunelace.audio.AppNoise(
        apply = { monitor.setNoise(it) },
        current = { monitor.headset.value?.brand?.noise },
    )

    /** A player opened or closed an audio session: attach the EQ and run the app's noise rule. Main thread. */
    fun onSession(session: Int, pkg: String?, opened: Boolean) {
        if (opened) {
            engine.open(session, pkg)
            val state = store.state.value
            val mode = if (state.perAppEq && pkg != null) profile(state)?.second?.appNoise?.get(pkg) else null
            appNoise.opened(session, mode)
        } else {
            engine.close(session)
            appNoise.closed(session)
        }
    }

    /** Held by the A/B button: everything plays without EQ while it is down. */
    @Volatile var bypass = false
        set(v) { field = v; engine.refresh() }

    /** True while the hearing test plays: the system-wide EQ steps aside so it doesn't colour the test tones. */
    val hearingTest = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Called whenever what the widget or tiles show may have changed. */
    var onSurfacesChanged: (() -> Unit)? = null

    init {
        engine.resolver = ::resolve
        scope.launch { _db.value = withContext(Dispatchers.IO) { runCatching { AutoEqDb.get(context) }.onFailure { Log.w("Core", "Preset database unreadable", it) }.getOrNull() } }
        scope.launch {
            // Battery and noise updates arrive every few seconds; only the settings, the headset and the presets change the EQ.
            combine(store.state, monitor.headset.map { it?.address }.distinctUntilChanged(), db) { s, a, d -> Triple(s, a, d) }
                .distinctUntilChanged()
                .collect { (s, a, d) ->
                    val h = monitor.headset.value
                    if (h != null && h.address == a && d != null && s.devices[a] == null) adopt(h, d)
                    engine.refresh()
                }
        }
        scope.launch {
            combine(monitor.headset, store.state) { h, s -> h to h?.let { s.devices[it.address]?.eqEnabled } }
                .distinctUntilChanged()
                .debounce(400)
                .collect { runCatching { onSurfacesChanged?.invoke() } }
        }
        scope.launch {
            monitor.headset.map { it?.address }.distinctUntilChanged().collect { appNoise.reset() }
        }
        scope.launch {
            monitor.headset.collect { h ->
                val level = h?.let { dev.mainstein.tunelace.data.BatteryMath.levelOf(it) } ?: return@collect
                batteryHistory.record(h.address, level)
            }
        }
        scope.launch {
            combine(store.state.map { it.globalMode }, hearingTest) { on, testing -> on && !testing }.distinctUntilChanged()
                .collect { on -> if (on) engine.open(0, null) else engine.close(0) }
        }
    }

    /** First connection of a headset: find its AutoEq model by name and start from that preset. */
    private suspend fun adopt(h: Headset, db: AutoEqDb) {
        // Matching scans every preset: off the main thread.
        val match = withContext(Dispatchers.Default) { runCatching { db.match(h.name) }.getOrNull() }
        if (store.state.value.devices[h.address] != null) return
        store.updateDevice(h.address) {
            DeviceProfile(
                name = h.name,
                model = match?.name,
                preset = if (match != null) PresetRef(PresetKind.AUTOEQ, match.name) else PresetRef(),
                custom = match?.curve ?: EqCurve.FLAT,
            )
        }
    }

    fun profile(state: AppState = store.state.value): Pair<String, DeviceProfile>? {
        val h = monitor.headset.value ?: return null
        return h.address to (state.devices[h.address] ?: DeviceProfile(name = h.name))
    }

    fun curveOf(ref: PresetRef, p: DeviceProfile): EqCurve = when (ref.kind) {
        PresetKind.FLAT -> EqCurve.FLAT
        PresetKind.AUTOEQ -> _db.value?.find(ref.name)?.curve ?: EqCurve.FLAT
        PresetKind.BUILTIN -> BuiltinPresets.all[ref.name] ?: EqCurve.FLAT
        PresetKind.CUSTOM -> p.custom
        PresetKind.SAVED -> store.state.value.saved[ref.name] ?: p.custom
    }

    /** The curve a device actually plays: its preset plus the quick bass and treble. */
    fun effectiveCurve(p: DeviceProfile, ref: PresetRef = p.preset): EqCurve =
        dev.mainstein.tunelace.audio.Tone.apply(curveOf(ref, p), p.bass, p.treble)

    /** The EQ for a session owned by [pkg] (null for the global mix) on the connected headset. */
    fun resolve(pkg: String?): EqOutput {
        val state = store.state.value
        val (_, p) = profile(state) ?: return EqOutput.OFF
        if (!p.eqEnabled || bypass) return EqOutput.OFF
        val ref = (if (state.perAppEq && pkg != null) p.appPresets[pkg] else null) ?: p.preset
        val base = curveOf(ref, p)
        val curve = dev.mainstein.tunelace.audio.Tone.apply(base, p.bass, p.treble)
        val hearing = (p.hearing ?: state.hearing).takeIf { p.hearingCorrection && it.isValid }
        val left = Bands.gains(curve, hearing?.correction(hearing.left))
        val right = Bands.gains(curve, hearing?.correction(hearing.right))
        val boost = maxOf(left.max(), right.max(), 0f)
        // Balance only turns one side down, so it never needs headroom.
        val bal = p.balance.takeIf { it.isFinite() }?.coerceIn(-AppState.BALANCE, AppState.BALANCE) ?: 0f
        if (bal > 0f) for (i in left.indices) left[i] = (left[i] - bal).coerceAtLeast(-EqFilter.MAX_GAIN)
        if (bal < 0f) for (i in right.indices) right[i] = (right[i] + bal).coerceAtLeast(-EqFilter.MAX_GAIN)
        // Keep headroom for the largest boost; the limiter only has to catch what's left. The tone controls' own
        // preamp cut (meant for exported curves) is left out: the real boost already covers them.
        val preamp = minOf(base.preamp, -boost).coerceAtLeast(-24f)
        return EqOutput(true, preamp, left, right)
    }

    companion object {
        @Volatile private var instance: Core? = null
        fun get(context: Context): Core = instance ?: synchronized(this) {
            instance ?: Core(context.applicationContext).also { instance = it }
        }
    }
}
