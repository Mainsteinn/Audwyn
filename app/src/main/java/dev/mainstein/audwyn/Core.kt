package dev.mainstein.audwyn

import android.content.Context
import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEngine
import dev.mainstein.audwyn.audio.EqOutput
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterChannel
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.BuiltinPresets
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.data.Store
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(FlowPreview::class)
/** Process-wide state shared by the UI, the service, the widget and the tiles. Created once in [AudwynApp]. */
class Core private constructor(val context: Context) {
    val store = Store.get(context)
    val monitor = HeadsetMonitor(context)
    /** Whether an Audwyn screen is visible; MainActivity sets it. */
    val foreground = MutableStateFlow(false)
    val engine = EqEngine()
    val wired = dev.mainstein.audwyn.audio.WiredWatch(context)
    val volume = dev.mainstein.audwyn.audio.VolumeWatch(context)
    val sleepTimer: dev.mainstein.audwyn.audio.SleepTimer by lazy { dev.mainstein.audwyn.audio.SleepTimer(scope, dev.mainstein.audwyn.audio.SleepTimer.Phone(context)) }
    val batteryHistory = dev.mainstein.audwyn.data.BatteryHistory.get(context)
    val listening = dev.mainstein.audwyn.data.ListeningLog.get(context)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.w("Core", "Background task failed", e) })

    /** What the EQ plays for: the Bluetooth headset or wired headphones, whichever music goes to, or nothing. */
    val target: StateFlow<dev.mainstein.audwyn.audio.Target?> = combine(monitor.headset, wired.current, wired.route, ::pick).stateIn(
        scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, pick(monitor.headset.value, wired.current.value, wired.route.value),
    )

    private fun pick(h: Headset?, w: dev.mainstein.audwyn.audio.Target?, route: dev.mainstein.audwyn.audio.Route) =
        route.pick(h?.let { dev.mainstein.audwyn.audio.Target(it.address, it.name, false, it.model) }, w)

    private val _db = MutableStateFlow<AutoEqDb?>(null)
    val db: StateFlow<AutoEqDb?> = _db.asStateFlow()
    private var dbAsked = false

    /** Reads the presets the first time they are needed, so waking up after boot with nothing connected stays light. Main thread. */
    fun loadDb() {
        if (dbAsked) return
        dbAsked = true
        scope.launch { _db.value = withContext(Dispatchers.IO) {
            runCatching {
                AutoEqDb.get(context).also { db ->
                    // Read here, in the background, when a headset uses another measurement; everyone else skips that file.
                    store.state.value.devices.values.firstNotNullOfOrNull { it.measurement }?.let { db.find("", it) }
                }
            }.onFailure { Log.w("Core", "Preset database unreadable", it) }.getOrNull()
        } }
    }

    private val appNoise = dev.mainstein.audwyn.audio.AppNoise(
        apply = { monitor.setNoise(it) },
        current = { monitor.headset.value?.brand?.noise },
        rule = { pkg -> store.state.value.let { s -> if (s.perAppEq) profile(s)?.second?.appNoise?.get(pkg) else null } },
        modes = { monitor.headset.value?.switchable },
    )

    private var ruleEnd: kotlinx.coroutines.Job? = null

    /** A player opened or closed an audio session: attach the EQ and run the app's noise rule. Main thread. */
    fun onSession(session: Int, pkg: String?, opened: Boolean) {
        playback.onSession(session, pkg, opened)
        if (opened) {
            engine.open(session, pkg)
            if (pkg != null) appNoise.opened(session, pkg)
        } else {
            engine.close(session)
            appNoise.closed(session)
            ruleEnd?.cancel()
            ruleEnd = scope.launch { kotlinx.coroutines.delay(RULE_END_MS); appNoise.settle() }
        }
    }

    private val playback = dev.mainstein.audwyn.service.PlaybackWatch(context, this)

    /** Held by the A/B button: everything plays without EQ while it is down. */
    @Volatile var bypass = false
        set(v) { field = v; engine.refresh() }

    /** True while the hearing test plays: the system-wide EQ steps aside so it doesn't colour the test tones. */
    val hearingTest = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** True while a sound check tone plays. The EQ stays on, unlike in the hearing test; only listening time stops. */
    val soundCheck = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The hour of the day, 0..23. Replaced in tests. */
    internal var hour: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }

    /** Called whenever what the widget or tiles show may have changed. */
    var onSurfacesChanged: (() -> Unit)? = null

    init {
        engine.resolver = ::resolve
        monitor.appleOpened = store.state.value.appleLink
        monitor.strengthOf = { store.state.value.devices[it]?.noiseStrength }
        playback.start()
        scope.launch { foreground.collect { monitor.setForeground(it) } }
        scope.launch { combine(target, foreground) { t, v -> t != null || v }.first { it }; loadDb() }
        scope.launch {
            // Battery and noise updates arrive every few seconds; only the settings, the headset and the presets change the EQ.
            combine(store.state, target, db) { s, t, d -> Triple(s, t, d) }
                .distinctUntilChanged()
                .collect { (s, t, d) ->
                    // No name means a switch in the widget or a tile created the profile before the presets were read.
                    // Until Android knows a headset's name, its address stands in for it: too early to look for the model.
                    if (t != null && d != null && t.name != t.key && s.devices[t.key]?.name.let { it.isNullOrEmpty() || it == t.key }) adopt(t, d)
                    engine.refresh()
                }
        }
        scope.launch {
            // By name, three different AirPods are "AirPods Pro". Which ones they are is known a little after they connect.
            val exact = monitor.headset.map { h -> h?.brand?.model?.let { Triple(h.address, h.model, it) } }.distinctUntilChanged()
            // Only once the name was looked up, which is what the exact model may correct.
            val known = store.state.map { s -> s.devices.filterValues { it.name.isNotEmpty() }.mapValues { it.value.exact } }.distinctUntilChanged()
            combine(exact, known, db, ::Triple).collect { (e, k, d) ->
                val (address, name, model) = e ?: return@collect
                if (d != null && address in k && k[address] != model) refine(address, name, model, d)
            }
        }
        scope.launch {
            // Told only while noise cancelling is on, needed whenever it is switched: also after a new connection.
            val told = monitor.headset.map { h -> h?.brand?.noiseStrength?.let { h.address to it } }.distinctUntilChanged()
            // Only once the headset was set up, so this doesn't pass for a setting of its own.
            val known = store.state.map { s -> s.devices.filterValues { it.name.isNotEmpty() }.mapValues { it.value.noiseStrength } }.distinctUntilChanged()
            combine(told, known, ::Pair).collect { (t, k) ->
                val (address, strength) = t ?: return@collect
                if (address in k && k[address] != strength) store.updateDevice(address) { it.copy(noiseStrength = strength) }
            }
        }
        scope.launch {
            monitor.headset.map { it?.brand?.protocol == dev.mainstein.audwyn.bt.AirPodsControl.NAME }.distinctUntilChanged().collect { on ->
                if (on && !dev.mainstein.audwyn.bt.ClassicL2cap.works() && !store.state.value.appleLink) {
                    monitor.appleOpened = true
                    store.update { it.copy(appleLink = true) }
                }
            }
        }
        scope.launch {
            // The tiles and widget show the headset and the EQ of whatever plays now, wired included, in the app's theme.
            combine(monitor.headset, target, store.state, Strings.language) { h, t, s, l -> listOf(h, t, t?.let { k -> s.devices[k.key]?.let { listOf(it.eqEnabled, it.nightMode, it.nickname) } }, s.theme, s.dynamicColor, l) }
                .distinctUntilChanged()
                .debounce(400)
                .collect { runCatching { onSurfacesChanged?.invoke() } }
        }
        scope.launch {
            // Dynamic loudness follows the volume; Loudness rounds its steps, so only real changes rebuild the EQ.
            volume.level.map { dev.mainstein.audwyn.audio.Loudness.gains(it) }.distinctUntilChanged().collect {
                if (profile()?.second?.loudness == true) engine.refresh()
            }
        }
        scope.launch {
            // Volume on connect: wait for the phone's own volume restore (Bluetooth absolute volume) to finish first.
            // Only a headset that arrives while the app runs counts: one already connected at launch, or picking another
            // connected headset, leaves the volume alone.
            kotlinx.coroutines.flow.merge(monitor.arrivals, wired.arrivals).collectLatest { key ->
                val pct = store.state.value.devices[key]?.connectVolume ?: return@collectLatest
                kotlinx.coroutines.delay(1500)
                if (target.value?.key == key) volume.set(pct)
            }
        }
        scope.launch {
            // Night mode on connect: follows the clock once per connection. No alarm waits for the hour to come.
            kotlinx.coroutines.flow.merge(monitor.arrivals, wired.arrivals).collect { key ->
                val p = store.state.value.devices[key]?.takeIf { it.nightAtNight } ?: return@collect
                val night = dev.mainstein.audwyn.data.NightWindow.contains(hour(), p.nightStart, p.nightEnd)
                if (p.nightMode != night) store.updateDevice(key) { it.copy(nightMode = night) }
            }
        }
        scope.launch {
            // Noise control on connect: once per connection, so a later change on the headset or in the app stays.
            monitor.arrivals.collectLatest { key ->
                val mode = store.state.value.devices[key]?.connectNoise ?: return@collectLatest
                dev.mainstein.audwyn.bt.ConnectNoise.apply(key, mode, monitor.headset) { monitor.setNoise(it) }
            }
        }
        scope.launch {
            monitor.headset.map { it?.address }.distinctUntilChanged().collect { appNoise.reset() }
        }
        scope.launch {
            // Music often goes on by itself before the headset's controls are up, and a rule can be set while its app plays.
            // The short wait lets the mode to set on connect go first, and a few taps on the choices count once.
            val ready = monitor.headset.map { h -> h?.address.takeIf { h?.switchable != null } }
            val rules = store.state.map { s -> s.perAppEq to s.devices.mapValues { it.value.appNoise } }
            combine(ready.distinctUntilChanged(), rules.distinctUntilChanged()) { a, r -> a to r }.collectLatest { (address, _) ->
                if (address == null) return@collectLatest
                kotlinx.coroutines.delay(RULE_WAIT_MS)
                appNoise.update(dev.mainstein.audwyn.service.EarPause.isPlaying(context))
            }
        }
        scope.launch {
            // A shared headset gets the control link only while Audwyn is on screen. Leaving waits a few seconds,
            // so switching apps briefly or rotating doesn't drop and reopen the link.
            var wasVisible = foreground.value
            val which = monitor.headset.distinctUntilChanged { a, b -> a?.address == b?.address && a?.model == b?.model && a?.services == b?.services }
            combine(which, store.state.map { it.devices }.distinctUntilChanged(), foreground) { h, d, v ->
                (h != null && !v && shares(h, d[h.address])) to v
            }.distinctUntilChanged().collectLatest { (hold, visible) ->
                if (hold && wasVisible) kotlinx.coroutines.delay(LET_GO_MS)
                wasVisible = visible
                monitor.hold(hold)
            }
        }
        scope.launch {
            // Whoever had the controls may be done with them, or the headset is back in reach: opening Audwyn tries once more.
            foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                // AirPods that didn't answer are asked again too.
                if (monitor.headset.value?.run { busy || lost || apple } == true) monitor.reconnect()
                // An app that was only just left can need a moment to let go, as Audwyn does. With nothing to show, look again.
                for (wait in LOOK_AGAIN_MS) {
                    kotlinx.coroutines.delay(wait)
                    if (monitor.headset.value?.run { busy && brand == null } == true) monitor.reconnect()
                }
            }
        }
        scope.launch {
            monitor.headset.collectLatest { h ->
                val (level, of) = h?.let { dev.mainstein.audwyn.data.BatteryMath.reading(it) } ?: return@collectLatest
                // A level that holds for hours is still a reading: without it the graph and the time left would see a gap.
                while (true) {
                    batteryHistory.record(h.address, level, of = of)
                    kotlinx.coroutines.delay(dev.mainstein.audwyn.data.BatteryMath.REPEAT_SECONDS * 1000)
                }
            }
        }
        scope.launch {
            combine(store.state.map { it.globalMode }, hearingTest) { on, testing -> on && !testing }.distinctUntilChanged()
                .collect { on -> if (on) engine.open(0, null) else engine.close(0) }
        }
    }

    /** First connection of a headset: find its AutoEq model by name and start from that preset. */
    private suspend fun adopt(t: dev.mainstein.audwyn.audio.Target, db: AutoEqDb) {
        // Matching scans every preset: off the main thread. A plain jack has no name to match.
        // A car stereo, radio or speaker isn't a headphone model either: its EQ starts off, so its sound isn't touched.
        val speaker = monitor.headset.value?.let { it.address == t.key && !it.headphones } == true
        val match = if (t.key == "wired:jack" || speaker) null else withContext(Dispatchers.Default) { runCatching { db.match(t.model) ?: db.match(t.name) }.getOrNull() }
        store.updateDevice(t.key) { p ->
            if (p.name.isNotEmpty() && p.name != t.key) p
            // Keep what was already set in the moment before.
            else if (p != DeviceProfile()) p.copy(
                name = t.name.ifEmpty { t.key },
                model = p.model ?: match?.name,
                preset = if (p.preset == PresetRef() && match != null) PresetRef(PresetKind.AUTOEQ, match.name) else p.preset,
                custom = if (p.custom == EqCurve.FLAT && match != null) match.curve else p.custom,
            )
            else DeviceProfile(
                name = t.name.ifEmpty { t.key },
                eqEnabled = !speaker,
                model = match?.name,
                preset = if (match != null) PresetRef(PresetKind.AUTOEQ, match.name) else PresetRef(),
                custom = match?.curve ?: EqCurve.FLAT,
            )
        }
    }

    /** The headset [address], called [name], turned out to be [exact]: its preset becomes the one of that very model. */
    private suspend fun refine(address: String, name: String, exact: String, db: AutoEqDb) {
        fun entry(title: String?) = dev.mainstein.audwyn.bt.AppleModel.ofTitle(title)?.measured?.let { db.find(it) }
        // What Audwyn picked by itself so far: from an earlier look, or by the name.
        val guess = store.state.value.devices[address]?.exact?.let(::entry)
            ?: withContext(Dispatchers.Default) { runCatching { db.match(name) }.getOrNull() }
        store.updateDevice(address) { it.refined(exact, entry(exact), guess) }
    }

    /** Whether the controls of [h] are left to its maker's app while Audwyn isn't on screen: what [p] says, or what suits this phone. */
    fun shares(h: Headset, p: DeviceProfile? = store.state.value.devices[h.address]): Boolean =
        p?.shareLink ?: dev.mainstein.audwyn.bt.MakerApps.builtIn(context, h)

    /** Clears everything set for [key]. One that is connected is set up again at once, as on its first connection. */
    fun reset(key: String) = store.update { it.copy(devices = it.devices - key) }

    fun profile(state: AppState = store.state.value): Pair<String, DeviceProfile>? {
        val t = target.value ?: return null
        return t.key to (state.devices[t.key] ?: DeviceProfile(name = t.name))
    }

    fun curveOf(ref: PresetRef, p: DeviceProfile): EqCurve = when (ref.kind) {
        PresetKind.FLAT -> EqCurve.FLAT
        PresetKind.AUTOEQ -> _db.value?.find(ref.name, p.measurement.takeIf { ref.name == p.model })?.curve ?: EqCurve.FLAT
        PresetKind.BUILTIN -> BuiltinPresets.all[ref.name] ?: EqCurve.FLAT
        PresetKind.CUSTOM -> p.custom
        PresetKind.SAVED -> store.state.value.saved[ref.name] ?: p.custom
    }

    /** The curve a device actually plays: its preset plus the quick bass, treble and tilt. */
    fun effectiveCurve(p: DeviceProfile, ref: PresetRef = p.preset): EqCurve =
        dev.mainstein.audwyn.audio.Tone.apply(curveOf(ref, p).scaled(p.strength), p.bass, p.treble, p.tilt)

    /** What the headset plays without per-app rules: the curve with tone and, when on, dynamic loudness at [volume]. */
    fun playedCurve(p: DeviceProfile, volume: Float = this.volume.level.value): EqCurve {
        val toned = effectiveCurve(p)
        return if (p.loudness) dev.mainstein.audwyn.audio.Loudness.apply(toned, volume) else toned
    }

    /** The EQ for a session owned by [pkg] (null for the global mix) on the connected headset. */
    fun resolve(pkg: String?): EqOutput {
        val state = store.state.value
        val (_, p) = profile(state) ?: return EqOutput.OFF
        if (!p.eqEnabled || bypass) return EqOutput.OFF
        val ref = (if (state.perAppEq && pkg != null) p.appPresets[pkg] else null) ?: p.preset
        return output(p, ref, state)
    }

    /** The bands and preamp [p] plays with [ref], loudness, hearing correction and balance included. */
    fun output(p: DeviceProfile, ref: PresetRef = p.preset, state: AppState = store.state.value): EqOutput {
        val base = curveOf(ref, p).scaled(p.strength)
        val toned = dev.mainstein.audwyn.audio.Tone.apply(base, p.bass, p.treble, p.tilt)
        val curve = if (p.loudness) dev.mainstein.audwyn.audio.Loudness.apply(toned, volume.level.value) else toned
        val hearing = (p.hearing ?: state.hearing).takeIf { p.hearingCorrection && it.isValid }
        val leftResponse = Bands.response(curve, FilterChannel.LEFT)
        val rightResponse = if (curve.split) Bands.response(curve, FilterChannel.RIGHT) else leftResponse
        val left = Bands.gains(leftResponse, hearing?.correction(hearing.left))
        val right = Bands.gains(rightResponse, hearing?.correction(hearing.right))
        val boost = maxOf(left.max(), right.max(), 0f)
        // Balance only turns one side down, so it never needs headroom.
        val bal = p.balance.takeIf { it.isFinite() }?.coerceIn(-AppState.BALANCE, AppState.BALANCE) ?: 0f
        if (bal > 0f) for (i in left.indices) left[i] = (left[i] - bal).coerceAtLeast(-EqFilter.MAX_GAIN)
        if (bal < 0f) for (i in right.indices) right[i] = (right[i] + bal).coerceAtLeast(-EqFilter.MAX_GAIN)
        // Keep headroom for the largest boost; the limiter only has to catch what's left. The tone controls' own
        // preamp cut (meant for exported curves) is left out: the real boost already covers them.
        val preamp = minOf(base.preamp, -boost).coerceAtLeast(-24f)
        return EqOutput(true, preamp, left, right, p.nightMode, p.limiter, p.limiterThreshold)
    }

    companion object {
        private const val RULE_WAIT_MS = 1_000L
        private const val RULE_END_MS = 2_000L
        /** How long the control link of a shared headset outlives a glance at another app. */
        private const val LET_GO_MS = 3_000L
        private val LOOK_AGAIN_MS = listOf(6_000L, 15_000L)
        @Volatile private var instance: Core? = null
        fun get(context: Context): Core = instance ?: synchronized(this) {
            instance ?: Core(context.applicationContext).also { instance = it }
        }
    }
}
