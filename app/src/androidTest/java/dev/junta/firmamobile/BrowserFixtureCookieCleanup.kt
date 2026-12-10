package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertTrue

/** Register on the main thread, but await the real cleanup callback on the test thread. */
internal fun <A : ComponentActivity> awaitBrowserFixtureCookieCleanup(scenario: ActivityScenario<A>) {
    val done = CountDownLatch(1)
    val success = AtomicBoolean()
    scenario.onActivity {
        SessionThirdPartyCookies.afterCleanup {
            success.set(it)
            done.countDown()
        }
    }
    assertTrue("Cookie cleanup timed out", done.await(25, TimeUnit.SECONDS))
    assertTrue("Cookie cleanup failed", success.get())
    assertTrue("Network admission remains closed", SessionThirdPartyCookies.admitsNetwork())
}
