package dev.mainstein.audwyn

import java.lang.reflect.Method
import org.robolectric.Shadows.shadowOf
import org.robolectric.TestLifecycleApplication

/**
 * Robolectric starts this one in place of [AudwynApp]. All tests of a JVM share one [Core], and what waits on the main
 * thread when a test ends is thrown away: a flow of the core that was waiting there would never go on, and later tests
 * would find a core that no longer notices anything. So every test ends with an empty queue, whatever the order.
 */
class TestAudwynApp : AudwynApp(), TestLifecycleApplication {
    override fun beforeTest(method: Method) {}
    override fun prepareTest(test: Any) {}
    override fun afterTest(method: Method) = shadowOf(mainLooper).idle()
}
