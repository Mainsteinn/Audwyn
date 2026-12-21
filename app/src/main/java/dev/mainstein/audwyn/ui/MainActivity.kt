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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermissions() }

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
            AudwynTheme(dynamic, mode) { App(core, ::askPermissions) }
        }
        if (core.monitor.hasPermission()) onPermissions() else askPermissions()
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
    val go: (Tab) -> Unit = { t -> if (t == tab) { tool = null; settingsPage = null }; tab = t }
    val undo = remember { UndoState() }
    androidx.compose.runtime.CompositionLocalProvider(LocalUndo provides undo) {
    Box(Modifier.fillMaxSize().background(p.bg)) {
        AnimatedContent(tab, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) }, label = "tab") { t ->
            when (t) {
                Tab.DEVICE -> DeviceScreen(core, askPermissions, onOpen = { tab = it }, onTool = { tool = it; tab = Tab.TOOLS })
                Tab.SOUND -> EqScreen(core)
                Tab.TOOLS -> ToolsScreen(core, tool) { tool = it }
                Tab.SETTINGS -> SettingsScreen(core, settingsPage) { settingsPage = it }
            }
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

@Composable
private fun FloatingNav(selected: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.navigationBarsPadding().padding(bottom = 14.dp)
            .shadow(10.dp, RoundedCornerShape(30.dp), ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.16f))
            .clip(RoundedCornerShape(30.dp)).background(p.surface)
            .border(1.dp, p.line, RoundedCornerShape(30.dp)).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Tab.entries.forEach { t ->
            val on = t == selected
            val bg by animateColorAsState(if (on) p.primary else p.surface, tween(180), label = "nav")
            Row(
                Modifier.animateContentSize(tween(180)).height(42.dp).clip(RoundedCornerShape(22.dp)).background(bg)
                    .clickable(role = Role.Tab) { onSelect(t) }
                    .semantics { contentDescription = S(t.label) }
                    .padding(horizontal = if (on) 16.dp else 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(t.icon, if (on) p.onPrimary else p.muted, 20.dp)
                if (on) {
                    Spacer(Modifier.width(7.dp))
                    Text(S(t.label), color = p.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
