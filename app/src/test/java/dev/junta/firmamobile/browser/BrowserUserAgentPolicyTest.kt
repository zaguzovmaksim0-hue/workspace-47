package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserUserAgentPolicyTest {
    @Test
    fun derivesDesktopFromActualChromiumToken() {
        val mobile = "Mozilla/5.0 (Linux; Android 15; K; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/143.0.7499.52 Mobile Safari/537.36"
        val expected = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/143.0.7499.52 Safari/537.36"
        assertEquals(expected, BrowserUserAgentPolicy.desktop(mobile))
        assertEquals(expected, BrowserUserAgentPolicy.desktop(expected))
    }

    @Test
    fun malformedInputsAreNotGivenInventedChromiumVersions() {
        for (raw in listOf("", "garbage", "Chrome/xx", "Chrome/123", "Chrome/1.2.3.4 Chrome/5.6.7.8",
            "Chrome/1.2.3.4\r\nHeader: value", "FakeChrome/1.2.3.4", "Chrome/1.2.3.4.5")) {
            assertEquals(raw, BrowserUserAgentPolicy.desktop(raw))
        }
    }

    @Test
    fun seededFiveHundredUserAgentsPreserveVersionAndAreIdempotent() {
        val random = Random(749952)
        repeat(500) { index ->
            val version = List(4) { random.nextInt(0, 100000).toString() }.joinToString(".")
            val androidVersion = random.nextInt(8, 20)
            val raw = "Mozilla/5.0 (Linux; Android $androidVersion; Model$index; wv) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/$version Mobile Safari/537.36"
            val desktop = BrowserUserAgentPolicy.desktop(raw)
            assertTrue(desktop.contains("Chrome/$version "))
            assertTrue(desktop.contains("X11; Linux x86_64"))
            for (token in listOf("Mobile", "wv", "Android", "Version/4.0", "Model$index")) {
                assertFalse(token, desktop.contains(token))
            }
            assertEquals(desktop, BrowserUserAgentPolicy.desktop(desktop))
            val malformed = if (index % 2 == 0) raw.replace("Chrome/$version", "Chrome/nope") else "$raw\n"
            assertEquals(malformed, BrowserUserAgentPolicy.desktop(malformed))
        }
    }
}
