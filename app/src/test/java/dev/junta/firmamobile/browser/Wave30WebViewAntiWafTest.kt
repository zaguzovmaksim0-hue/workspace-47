package dev.junta.firmamobile.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave30WebViewAntiWafTest {
    private val stockWebViewUa =
        "Mozilla/5.0 (Linux; Android 16; 24069PC21G Build/AQ3A.250129.001; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/135.0.7049.111 Mobile Safari/537.36"

    @Test
    fun mobileStripsWebViewMarkersAndPreservesRealChromeVersion() {
        val cleaned = BrowserUserAgentPolicy.mobile(stockWebViewUa)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Chrome/135.0.7049.111"))
        assertTrue(cleaned.contains("Mobile Safari/537.36"))
        assertEquals(
            "Mozilla/5.0 (Linux; Android 16; 24069PC21G Build/AQ3A.250129.001) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.7049.111 Mobile Safari/537.36",
            cleaned,
        )
    }

    @Test
    fun mobileIsIdempotentAndCompatibleWithDesktopMode() {
        val once = BrowserUserAgentPolicy.mobile(stockWebViewUa)
        val twice = BrowserUserAgentPolicy.mobile(once)
        assertEquals(once, twice)
        assertEquals(
            BrowserUserAgentPolicy.desktop(stockWebViewUa),
            BrowserUserAgentPolicy.desktop(once),
        )
    }

    @Test
    fun mobilePassesThroughUnrecognizedOrControlCharacterUserAgents() {
        val custom = "CustomAgent/1.0"
        val withControl = "$stockWebViewUa\r\nX-Injected: 1"
        assertEquals(custom, BrowserUserAgentPolicy.mobile(custom))
        assertEquals(withControl, BrowserUserAgentPolicy.mobile(withControl))
    }
}
