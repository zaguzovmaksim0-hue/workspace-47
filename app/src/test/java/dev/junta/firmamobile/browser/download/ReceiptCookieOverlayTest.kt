package dev.junta.firmamobile.browser.download

import kotlin.random.Random
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptCookieOverlayTest {
    @Test fun namesChangedOnAnIssuerDoNotReviveWhenARedirectReturnsToIt() {
        val source = "https://sede.example.es/resguardo/1".toHttpUrl()
        val other = "https://sede.example.es:8443/resguardo/2".toHttpUrl()
        val jar = ReceiptCookieOverlay()
        jar.save(source, listOf("sid=; Max-Age=0; Path=/", "hop=private; Path=/"))
        assertEquals("lang=es; hop=private", jar.header(source, "sid=old; lang=es"))
        assertEquals("sid=other", jar.header(other, "sid=other"))
        assertEquals("lang=es", jar.header(source, "sid=old; lang=es"))
    }

    @Test fun seedBindsEveryChangeToThePortHostAndSlashDelimitedCookiePath() {
        val rng = Random(0x470a03)
        repeat(600) { index ->
            val domain = "s" + rng.nextInt(1_000_000) + ".example.es"
            val port = rng.nextInt(10000, 30000)
            val route = "/r" + rng.nextInt(100_000)
            val name = "c" + rng.nextInt(1000)
            val source = "https://$domain:$port$route/start".toHttpUrl()
            val host = if (index % 8 == 1) "other.$domain" else domain
            val nextPort = if (index % 8 == 2) port + 1 else port
            val path = when (index % 8) {
                3 -> route + "2/next"
                4 -> "/"
                5 -> route
                else -> "$route/next"
            }
            val target = "https://$host:$nextPort$path".toHttpUrl()
            val delete = index % 2 == 0
            val jar = ReceiptCookieOverlay()
            val header = if (delete) "$name=; Max-Age=0; Path=$route" else "$name=new; Secure; Path=$route"
            jar.save(source, listOf(header))
            val expected = when {
                index % 8 in 1..4 -> "$name=browser; lang=es"
                delete -> "lang=es"
                else -> "lang=es; $name=new"
            }
            assertEquals("case=$index", expected, jar.header(target, "$name=browser; lang=es"))
        }
    }

    @Test fun anOversizedSetOfRepeatedHeadersIsNotTreatedAsACompleteResponse() {
        val url = "https://sede.example.es/".toHttpUrl()
        val jar = ReceiptCookieOverlay()
        jar.save(url, List(64) { "one=v$it; Path=/" })
        assertEquals("other=current; one=v63", jar.header(url, "other=current"))
        jar.save(url, List(65) { "one=v$it; Path=/" })
        assertNull(jar.header(url, "other=current"))
    }

    @Test fun cookieBudgetNeverFallsBackToStaleBrowserCredentials() {
        val origin = "https://sede.example.es/".toHttpUrl()
        val other = "https://otro.example.es/".toHttpUrl()
        val jar = ReceiptCookieOverlay()
        jar.save(origin, List(64) { "c$it=v; Path=/" })
        jar.save(origin, listOf("new=1; Path=/"))
        assertNull(jar.header(origin, "sid=browser"))
        assertEquals("sid=other", jar.header(other, "sid=other"))
    }
}
