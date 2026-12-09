package dev.junta.firmamobile.browser

import android.net.Uri
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave15BrowserLinksAndUaPropertyTest {
    @Test fun onlyTypedAddressesNormalizeTheHostAndPreserveOpaquePortalState() {
        val random = Random(150501)
        val domains = listOf(
            "Sede.SEG-Social.GOB.ES" to "sede.seg-social.gob.es",
            "Agència.Example" to "xn--agncia-4ua.example",
            "ESPAÑA.Example" to "xn--espaa-rta.example",
        )
        val margins = listOf("", " ", "\u00a0", "\u200b", "\u202f\ufeff")
        repeat(300) {
            val (host, ascii) = domains.random(random)
            val scheme = listOf("", "https://", "HTTPS://").random(random)
            val port = listOf("", ":443", ":8443").random(random)
            val tail = "/carpeta/../Doc%2F" + random.nextInt(9000) + "?state=A+B%252F#P"
            val dot = if (random.nextBoolean()) "." else ""
            val draft = margins.random(random) + scheme + host + dot + port + tail + margins.random(random)
            val expected = "https://" + ascii + port + tail
            assertEquals(draft, expected, PublicBrowserAddress.parseUserInput(draft)?.toASCIIString())
            assertEquals(expected, PublicBrowserAddress.parseUserInput(expected)?.toASCIIString())
        }
        assertNull(PublicBrowserAddress.parseNavigation("https://sede.example./"))
        assertNull(PublicBrowserAddress.parse("https://sede.example./"))
        for (draft in listOf("sede.example..", "http://sede.example", "localhost.", "127.0.0.1.",
            "sede\u200b.example", "sede.example\n", "\u202esede.example", "sede.example/a\u200bb")) {
            assertNull(draft, PublicBrowserAddress.parseUserInput(draft))
        }
    }

    @Test fun repeatedIdenticalChromeProductsProduceOneDesktopProductButConflictsKeepTheSystemUa() {
        val random = Random(150502)
        repeat(150) {
            val version = List(4) { random.nextInt(10000).toString() }.joinToString(".")
            val mobile = "Mozilla/5.0 (Linux; Android 15; wv) Chrome/" + version + " Mobile Safari/537.36"
            val desktop = BrowserUserAgentPolicy.desktop(mobile)
            assertTrue(desktop.contains("Chrome/" + version + " Safari/"))
            assertFalse(desktop.contains("Mobile"))
            assertEquals(desktop, BrowserUserAgentPolicy.desktop(mobile + " Chrome/" + version))
            assertEquals(desktop, BrowserUserAgentPolicy.desktop(desktop))
            val ambiguous = mobile + " Chrome/invalid"
            assertEquals(ambiguous, BrowserUserAgentPolicy.desktop(ambiguous))
        }
    }

    @Test fun theDestinationLabelMatchesTheActualRequestedPackageAndDoesNotChangeRouting() {
        val known = mapOf(
            "es.aeat.pin24h" to "Cl@ve",
            "es.gob.carpeta" to "Mi Carpeta Ciudadana",
            "es.gob.fnmt.dniesmartconnect" to "DNIe Remote",
            "es.gob.interior.policia.midni" to "MiDNI",
        )
        val random = Random(150503)
        repeat(120) {
            val name = known.keys.random(random)
            val target = listOf(name, name.uppercase(Locale.ROOT), name + ".demo").random(random)
            val raw = "intent://go?state=" + it + "#Intent;scheme=clave;package=" + target + ";end"
            val link = checkNotNull(ExternalAppLink.parse(raw))
            assertEquals(known[target], link.contactDestination)
            assertEquals(target, link.minimalIntent().`package`)
            assertEquals("clave://go?state=" + it, link.uri.toString())
        }
        assertNull(checkNotNull(ExternalAppLink.parse("clave://go")).contactDestination)
        assertNull(ExternalAppLink.parse("intent://go#Intent;scheme=clave;package=es.gob.afirma;end"))
        val request = ExternalHandoff.Request(
            ExternalHandoff.Kind.AUTOFIRMA, Uri.parse("afirma://selectcert?id=sample"), 0, "sede.example",
        )
        assertEquals("es.gob.afirma", ExternalHandoff.intentFor(request)?.`package`)
    }

    @Test fun renewedLeaseCannotBeObservedAsTheOldOneAndOnlyADepartedOwnerReturnsOnce() {
        val random = Random(150504)
        val owner = Any()
        var duringClock = {}
        var ticks = 0L
        val lease = BrowserExternalReturnLease<Any> { duringClock(); ticks }
        repeat(240) { i ->
            val epoch = i.toLong() * 2
            val token = lease.begin(owner, epoch)
            duringClock = { duringClock = {}; lease.begin(owner, epoch + 1); Unit }
            assertFalse(lease.matches(owner, epoch))
            lease.cancel(token)
            assertTrue(lease.markDeparture(owner, epoch + 1))
            val elapsed = listOf(0L, 1L, 299_999_999_999L, 300_000_000_000L).random(random)
            ticks += elapsed
            assertEquals(elapsed < 300_000_000_000L, lease.consume(owner, epoch + 1))
            assertFalse(lease.consume(owner, epoch + 1))
        }
    }
}
