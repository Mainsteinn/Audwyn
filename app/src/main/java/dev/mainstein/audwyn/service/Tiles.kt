package dev.mainstein.audwyn.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.ui.MainActivity

/** Quick Settings tile that turns the EQ on or off for the connected headset. */
class EqTileService : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        val core = Core.get(this)
        val (address, _) = core.profile() ?: return
        core.store.updateDevice(address) { it.copy(eqEnabled = !it.eqEnabled) }
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val p = Core.get(this).profile()
        tile.label = getString(R.string.tile_eq)
        if (android.os.Build.VERSION.SDK_INT >= 29) tile.subtitle = p?.second?.let { dev.mainstein.audwyn.ui.Labels.of(it) } ?: getString(R.string.no_headset)
        tile.state = when { p == null -> Tile.STATE_UNAVAILABLE; p.second.eqEnabled -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        tile.updateTile()
    }
}

/** Quick Settings tile for night mode on the connected headset. It needs the EQ, so turning it on turns both on. */
class NightModeTileService : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        val core = Core.get(this)
        val (address, _) = core.profile() ?: return
        core.store.updateDevice(address) { if (it.nightMode && it.eqEnabled) it.copy(nightMode = false) else it.copy(nightMode = true, eqEnabled = true) }
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val p = Core.get(this).profile()?.second
        tile.label = getString(R.string.night_mode)
        if (android.os.Build.VERSION.SDK_INT >= 29) tile.subtitle = p?.let { dev.mainstein.audwyn.ui.Labels.of(it) } ?: getString(R.string.no_headset)
        tile.state = when { p == null -> Tile.STATE_UNAVAILABLE; p.nightMode && p.eqEnabled -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        tile.updateTile()
    }
}

/** Quick Settings tile that steps through Off, Transparency and ANC on headsets with a supported protocol. */
class NoiseTileService : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        val core = Core.get(this)
        val h = core.monitor.headset.value ?: return
        if (h.link == HeadsetMonitor.HELD) { openAudwyn(); return }
        val modes = h.switchable ?: return
        val target = modes[(modes.indexOf(h.brand?.noise) + 1) % modes.size]
        core.monitor.setNoise(target)
        render(target) // show the pick now; the headset's answer arrives a moment later
    }

    /** While the controls are shared with the headset's own app, Audwyn only has them on screen. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openAudwyn() {
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(open)
    }

    private fun render(pick: NoiseMode? = null) {
        val tile = qsTile ?: return
        val h = Core.get(this).monitor.headset.value
        val held = h?.link == HeadsetMonitor.HELD
        val b = h?.brand
        val mode = pick ?: b?.noise
        tile.label = getString(R.string.tile_noise)
        if (android.os.Build.VERSION.SDK_INT >= 29) tile.subtitle = when (mode) { NoiseMode.ANC -> "ANC"; NoiseMode.TRANSPARENCY -> getString(R.string.transparency); NoiseMode.OFF -> getString(R.string.off); null -> if (held) getString(R.string.open_audwyn) else "" }
        tile.icon = Icon.createWithResource(this, when (mode) { NoiseMode.TRANSPARENCY -> R.drawable.ic_transparency; NoiseMode.OFF -> R.drawable.ic_noise_off; else -> R.drawable.ic_anc })
        tile.state = when { held -> Tile.STATE_INACTIVE; h?.switchable == null -> Tile.STATE_UNAVAILABLE; mode == NoiseMode.ANC || mode == NoiseMode.TRANSPARENCY -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        tile.updateTile()
    }
}

object Tiles {
    fun refresh(context: Context) {
        TileService.requestListeningState(context, ComponentName(context, EqTileService::class.java))
        TileService.requestListeningState(context, ComponentName(context, NoiseTileService::class.java))
        TileService.requestListeningState(context, ComponentName(context, NightModeTileService::class.java))
    }
}
