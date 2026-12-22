package dev.mainstein.audwyn.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.bt.NoiseMode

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
        val b = core.monitor.headset.value?.brand ?: return
        if (b.noiseModes.isEmpty() || !b.noiseSettable) return
        val i = b.noiseModes.indexOf(b.noise)
        val target = b.noiseModes[(i + 1) % b.noiseModes.size]
        core.monitor.setNoise(target)
        render(target) // show the pick now; the headset's answer arrives a moment later
    }

    private fun render(pick: NoiseMode? = null) {
        val tile = qsTile ?: return
        val b = Core.get(this).monitor.headset.value?.brand
        val mode = pick ?: b?.noise
        tile.label = getString(R.string.tile_noise)
        if (android.os.Build.VERSION.SDK_INT >= 29) tile.subtitle = when (mode) { NoiseMode.ANC -> "ANC"; NoiseMode.TRANSPARENCY -> getString(R.string.transparency); NoiseMode.OFF -> getString(R.string.off); null -> "" }
        tile.icon = Icon.createWithResource(this, when (mode) { NoiseMode.TRANSPARENCY -> R.drawable.ic_transparency; NoiseMode.OFF -> R.drawable.ic_noise_off; else -> R.drawable.ic_anc })
        tile.state = when { b == null || b.noiseModes.isEmpty() || !b.noiseSettable -> Tile.STATE_UNAVAILABLE; mode == NoiseMode.ANC || mode == NoiseMode.TRANSPARENCY -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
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
