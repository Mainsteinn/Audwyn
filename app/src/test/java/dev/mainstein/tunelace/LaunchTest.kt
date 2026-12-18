package dev.mainstein.tunelace

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.tunelace.ui.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
class LaunchTest {
    @Config(sdk = [28])
    @Test fun launchesOnPie() = launch()

    @Config(sdk = [35])
    @Test fun launchesOnRecent() = launch()

    @Config(sdk = [36])
    @Test fun launchesWithPermission() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS)
        launch()
        val svc = Robolectric.buildService(dev.mainstein.tunelace.service.TunelaceService::class.java).create().startCommand(0, 1)
        repeat(3) { ShadowLooper.idleMainLooper(); Thread.sleep(200) }
        svc.destroy()
    }

    private fun launch() {
        @Suppress("UNCHECKED_CAST")
        val startup = Class.forName("androidx.startup.InitializationProvider") as Class<android.content.ContentProvider>
        Robolectric.buildContentProvider(startup).create("dev.mainstein.tunelace.androidx-startup")
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        repeat(5) { ShadowLooper.idleMainLooper(); Thread.sleep(200) }
        c.pause().stop().destroy()
    }

    @Config(sdk = [35])
    @Test fun crashScreenShowsReport() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        java.io.File(app.filesDir, "last_crash.txt").writeText("java.lang.IllegalStateException: test")
        val a = Robolectric.buildActivity(CrashActivity::class.java).setup().get()
        org.junit.Assert.assertFalse(a.isFinishing)
    }
}
