package dev.mainstein.tunelace

import android.app.Application
import dev.mainstein.tunelace.service.Tiles
import dev.mainstein.tunelace.widget.TunelaceWidget
import kotlinx.coroutines.launch

class TunelaceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        val core = Core.get(this)
        core.onSurfacesChanged = {
            core.scope.launch { runCatching { TunelaceWidget.update(this@TunelaceApp) } }
            runCatching { Tiles.refresh(this) }
        }
        core.monitor.start()
    }
}
