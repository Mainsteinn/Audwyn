package dev.mainstein.audwyn

import java.lang.reflect.Method
import kotlinx.coroutines.cancel
import org.robolectric.Shadows.shadowOf
import org.robolectric.TestLifecycleApplication

/**
 * Robolectric starts this one in place of [AudwynApp], once per test. Whatever waits for the main thread when a test
 * ends is thrown away, so a [Core] that was still at work then, reading the presets for example, would never go on.
 * Every test therefore gets a core of its own, and none depends on the ones before it.
 */
class TestAudwynApp : AudwynApp(), TestLifecycleApplication {
    override fun onCreate() {
        val instance = Core::class.java.getDeclaredField("instance").apply { isAccessible = true }
        (instance.get(null) as Core?)?.let { it.scope.cancel(); it.engine.shutdown() }
        instance.set(null, null)
        super.onCreate()
    }

    override fun beforeTest(method: Method) {}
    override fun prepareTest(test: Any) {}
    override fun afterTest(method: Method) = shadowOf(mainLooper).idle()
}
