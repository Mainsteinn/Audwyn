package dev.mainstein.audwyn.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.offset
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.service.AudwynService

enum class Tab(@androidx.annotation.StringRes val label: Int, val icon: Int) {
    DEVICE(R.string.tab_device, R.drawable.ic_device),
    SOUND(R.string.tab_sound, R.drawable.ic_eq),
    TOOLS(R.string.tools, R.drawable.ic_tools),
    SETTINGS(R.string.settings, R.drawable.ic_settings),
}

class MainActivity : ComponentActivity() {
    private lateinit var core: Core

    /** The user tapped Allow, and Android would have had no reason to explain before asking. */
    private var askedByTap = false

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // After two refusals Android answers no without showing anything: the app's settings page still works.
        if (askedByTap && !core.monitor.hasPermission() && !mayExplain()) openAppSettings(this)
        askedByTap = false
        onPermissions()
    }

    private fun mayExplain() = Build.VERSION.SDK_INT >= 31 && shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        dev.mainstein.audwyn.Strings.attach(this)
        core = Core.get(this)
        val initialDynamic = core.store.state.value.dynamicColor
        val initialMode = core.store.state.value.theme
        setContent {
            // Only the colour setting: the whole tree shouldn't recompose on every settings change.
            val dynamic by remember { core.store.state.map { it.dynamicColor }.distinctUntilChanged() }
                .collectAsState(initialDynamic)
            val mode by remember { core.store.state.map { it.theme }.distinctUntilChanged() }
                .collectAsState(initialMode)
            AudwynTheme(dynamic, mode) { App(core, { askedByTap = !mayExplain(); askPermissions() }) }
        }
        // Asked once per start: turning the phone after a no would ask again, and a second no is for good.
        if (core.monitor.hasPermission()) onPermissions() else if (savedInstanceState == null) askPermissions()
    }

    override fun onStart() {
        super.onStart()
        core.foreground.value = true
    }

    override fun onStop() {
        super.onStop()
        core.foreground.value = false
    }

    override fun onResume() {
        super.onResume()
        // Also picks up a permission granted in system settings while the app was away.
        if (core.monitor.hasPermission()) onPermissions()
    }

    private fun askPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.isEmpty()) onPermissions() else permissions.launch(wanted.toTypedArray())
    }

    private fun onPermissions() {
        if (!core.monitor.hasPermission()) return
        core.monitor.start()
        core.monitor.refresh()
        AudwynService.start(this)
    }
}

@Composable
fun App(core: Core, askPermissions: () -> Unit, initial: Tab = Tab.DEVICE, initialTool: Tool? = null, initialSettings: SettingsPage? = null) {
    val p = LocalPalette.current
    var tab by rememberSaveable { mutableStateOf(initial) }
    // The page open inside Tools and Settings; tapping the tab again goes back to its top.
    var tool by rememberSaveable { mutableStateOf(initialTool) }
    var settingsPage by rememberSaveable { mutableStateOf(initialSettings) }
    // Tapping the tab that is already open closes its page, or goes back to the top of the list.
    var top by remember { mutableIntStateOf(0) }
    val go: (Tab) -> Unit = { t ->
        if (t == tab) {
            val page = when (t) { Tab.TOOLS -> tool; Tab.SETTINGS -> settingsPage; else -> null }
            if (page == null) top++
            tool = null; settingsPage = null
        }
        tab = t
    }
    // Every tab stays where it was scrolled to while another one is open.
    val kept = rememberSaveableStateHolder()
    val undo = remember { UndoState() }
    androidx.compose.runtime.CompositionLocalProvider(LocalUndo provides undo, LocalToTop provides top) {
    Box(Modifier.fillMaxSize().background(p.bg)) {
        AnimatedContent(tab, transitionSpec = { sideMotion(targetState.ordinal > initialState.ordinal, 4, 210) }, label = "tab") { t ->
            Page { kept.SaveableStateProvider(t) { when (t) {
                Tab.DEVICE -> DeviceScreen(core, askPermissions, onOpen = { tab = it }, onTool = { tool = it; tab = Tab.TOOLS })
                Tab.SOUND -> EqScreen(core)
                Tab.TOOLS -> ToolsScreen(core, tool) { tool = it }
                Tab.SETTINGS -> SettingsScreen(core, settingsPage) { settingsPage = it }
            } } }
        }
        // Content fades out under the menu instead of showing hard edges through it.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().height(84.dp)
                .background(Brush.verticalGradient(listOf(p.bg.copy(alpha = 0f), p.bg.copy(alpha = 0.92f), p.bg)))
        )
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()).background(p.bg))
        UndoBar(undo, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 84.dp))
        FloatingNav(tab, Modifier.align(Alignment.BottomCenter), go)
        StartNotices(core)
    }
    }
}

/** The menu: one pill that slides to the chosen tab and opens up for its name. */
@Composable
private fun FloatingNav(selected: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    // How far each tab is chosen, 0 to 1. Read only while measuring and drawing, so moving the pill recomposes nothing.
    val on = Tab.entries.map { t -> animateFloatAsState(if (t == selected) 1f else 0f, spring(0.86f, 420f), label = "nav") }
    val left = remember { FloatArray(Tab.entries.size) }
    val wide = remember { FloatArray(Tab.entries.size) }
    Row(
        modifier.navigationBarsPadding().padding(bottom = 14.dp)
            .shadow(10.dp, RoundedCornerShape(30.dp), ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.16f))
            .clip(RoundedCornerShape(30.dp)).background(p.surface)
            .border(1.dp, p.line, RoundedCornerShape(30.dp)).padding(6.dp)
            .drawBehind {
                // Between two tabs the pill is where they would balance, on its way from one to the other.
                var sum = 0f; var x = 0f; var w = 0f
                on.forEachIndexed { i, f -> val k = f.value.coerceIn(0f, 1f); sum += k; x += k * left[i]; w += k * wide[i] }
                if (sum > 0f) drawRoundRect(p.primary, Offset(x / sum, 0f), Size(w / sum, size.height), CornerRadius(22.dp.toPx()))
            },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Tab.entries.forEachIndexed { i, t ->
            val f = on[i]
            Row(
                Modifier.onPlaced { left[i] = it.positionInParent().x; wide[i] = it.size.width.toFloat() }
                    .height(42.dp).clip(RoundedCornerShape(22.dp))
                    .selectable(t == selected, role = Role.Tab) { onSelect(t) }
                    .semantics { contentDescription = S(t.label) }
                    .layout { item, limits ->
                        val side = (13.dp.toPx() + 3.dp.toPx() * f.value).roundToInt().coerceAtLeast(0)
                        val placed = item.measure(limits.offset(-2 * side))
                        layout(placed.width + 2 * side, placed.height) { placed.place(side, 0) }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val art = painterResource(t.icon)
                Spacer(Modifier.size(20.dp).drawBehind { with(art) { draw(size, colorFilter = ColorFilter.tint(lerp(p.muted, p.onPrimary, f.value.coerceIn(0f, 1f)))) } })
                Text(
                    S(t.label),
                    Modifier.clearAndSetSemantics {}.clipToBounds().layout { text, limits ->
                        // Unfolds from the icon at its own size instead of being squeezed.
                        val whole = text.measure(limits.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                        val gap = 7.dp.roundToPx()
                        val k = f.value.coerceIn(0f, 1f)
                        layout(((whole.width + gap) * k).roundToInt(), whole.height) { if (k > 0f) whole.placeWithLayer(gap, 0) { alpha = ((k - 0.35f) / 0.65f).coerceIn(0f, 1f) } }
                    },
                    color = p.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}
