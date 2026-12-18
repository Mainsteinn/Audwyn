package dev.mainstein.tunelace

import android.app.Application
import android.content.Context
import dev.mainstein.tunelace.service.Tiles
import dev.mainstein.tunelace.widget.TunelaceWidget
import kotlinx.coroutines.launch

class TunelaceApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Before the library start-up providers run, so a failure there is reported too.
        if (!CrashLog.isCrashProcess()) CrashLog.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        if (CrashLog.isCrashProcess()) return
        val core = Core.get(this)
        core.onSurfacesChanged = {
            core.scope.launch { runCatching { TunelaceWidget.update(this@TunelaceApp) } }
            runCatching { Tiles.refresh(this) }
        }
        core.monitor.start()
    }
}
