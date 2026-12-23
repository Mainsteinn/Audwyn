package dev.mainstein.audwyn

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import dev.mainstein.audwyn.service.Tiles
import dev.mainstein.audwyn.widget.AudwynWidget
import kotlinx.coroutines.launch

open class AudwynApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Strings.init(this)
        // Before the library start-up providers run, so a failure there is reported too.
        if (!CrashLog.isCrashProcess()) CrashLog.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        if (CrashLog.isCrashProcess()) return
        val core = Core.get(this)
        core.onSurfacesChanged = {
            core.scope.launch { runCatching { AudwynWidget.update(this@AudwynApp) } }
            runCatching { Tiles.refresh(this) }
        }
        core.monitor.start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Strings.changed(newConfig)
    }
}
