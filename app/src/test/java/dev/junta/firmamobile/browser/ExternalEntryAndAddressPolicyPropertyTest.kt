package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery
import dev.junta.firmamobile.afirma.external.ExternalAfirmaEnvelope
import dev.junta.firmamobile.afirma.external.ExternalAfirmaInbox
import dev.junta.firmamobile.afirma.external.ExternalLaunch
import dev.junta.firmamobile.afirma.external.SigningAdmission
import java.io.Reader
import java.io.StringReader
import java.nio.charset.CharacterCodingException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalEntryAndAddressPolicyPropertyTest {
    @Test fun anExternalViewMustBeOneBoundedHierarchicalDelivery() {
        val view = ExternalAfirmaEnvelope.ACTION_VIEW
        val prefix = "AFIRMA://selectcert/?id="
        val maximum = prefix + "x".repeat(1_048_576 - prefix.length)
        assertSame(maximum, ExternalAfirmaEnvelope.accept(view, maximum))
        listOf("", "afirma:", "afirma://", "afirma://?id=x", "afirma:opaque", "afirma://a/b",
            "afirma://sign#fragment", "afirma://sign?x=%QQ", "afirma://sign?x=a\nb", maximum + "x").forEach {
            assertNull(ExternalAfirmaEnvelope.accept(view, it))
        }
        val random = Random(50137)
        repeat(96) {
            val request = "afirma://sign?i=" + random.nextInt(100_000)
            assertSame(request, ExternalAfirmaEnvelope.accept(view, request))
            assertNull(ExternalAfirmaEnvelope.accept("android.intent.action.SEND", request))
        }
    }

    @Test fun unsuccessfulLaunchReleasesOnlyItsOwnUnconsumedExternalDelivery() {
        var clock = 0L
        val inbox = ExternalAfirmaInbox(10) { clock }
        val uri = "afirma://sign?id=one"
        assertEquals(ExternalLaunch.UNAVAILABLE, inbox.launchPending(uri) { false })
        assertSame(ExternalAfirmaDelivery.None, inbox.take())
        assertEquals(ExternalLaunch.UNAVAILABLE, inbox.launchPending(uri) {
            clock += 10
            assertTrue(inbox.put(uri))
            false
        })
        assertEquals(uri, (inbox.take() as ExternalAfirmaDelivery.Fresh).rawUri)
        assertEquals(ExternalLaunch.OPENED, inbox.launchPending(uri) { true })
        assertEquals(ExternalLaunch.BUSY, inbox.launchPending(uri) { error("must not launch") })
        clock = Long.MIN_VALUE
        assertSame(ExternalAfirmaDelivery.Stale, inbox.take())
    }

    @Test fun aChangingOrReentrantPortalNeverGrantsASecondOwner() {
        val random = Random(66337)
        repeat(96) {
            val admission = SigningAdmission()
            val owner = Any()
            val old = Any()
            val nested = Any()
            val changeRegistry = random.nextBoolean()
            var firstCheck = true
            val register: () -> Boolean = {
                if (firstCheck) {
                    firstCheck = false
                    if (changeRegistry) admission.registerPortal(nested) { true }
                    else assertFalse(admission.tryAcquireExternal(nested))
                }
                false
            }
            admission.registerPortal(old, register)
            assertEquals(!changeRegistry, admission.tryAcquireExternal(owner))
            admission.releaseExternal(nested)
            assertEquals(!changeRegistry, admission.externalActive)
            admission.releaseExternal(owner)
            assertFalse(admission.externalActive)
        }
    }

    @Test fun onlyTheTypedHostIsEncodedAndTheCanonicalDestinationRoundTrips() {
        val random = Random(80215)
        val spellings = listOf("españa" to "xn--espaa-rta", "málaga" to "xn--mlaga-xqa", "a" to "a")
        repeat(120) {
            val (shown, ascii) = spellings.random(random)
            val port = listOf("", ":443", ":8443").random(random)
            val path = "/p%2F" + random.nextInt(20) + "?state=a+b%252F#f"
            val expected = "https://$ascii.example$port$path"
            val actual = PublicBrowserAddress.parseUserInput("  $shown.example$port$path  ")
            assertEquals(expected, actual?.toASCIIString())
            assertEquals(actual, PublicBrowserAddress.parseNavigation(expected))
        }
        assertNull(PublicBrowserAddress.parse("https://españa.example"))
        assertNull(PublicBrowserAddress.parseNavigation(" sede.example "))
        listOf("https://sede.agenciatributaria.gob.es", "https://sede.seg-social.gob.es").forEach {
            assertEquals(it, PublicBrowserAddress.parseUserInput(it.removePrefix("https://"))?.toASCIIString())
        }
    }

    @Test fun typedInputCannotGuessOrRewriteAmbiguousAndLocalDestinations() {
        listOf("http://sede.example", "file:///test", "data:text/plain,x", "content://documents/x",
            "javascript:sample", "https://name@portal.example", "127.0.0.1", "[::1]", "device.home.arpa",
            "service.local", "a\u200Db.example", "se\u202Ede.example", "sede\u3002example",
            "device.0x7f", "portal.example/a b", "https://portal.example:0443", "portal.example\n").forEach {
            assertNull(it, PublicBrowserAddress.parseUserInput(it))
        }
        // Never select the separate fass.example host even on an IDNA-2003 implementation.
        assertFalse(PublicBrowserAddress.parseUserInput("faß.example")?.host == "fass.example")
    }

    @Test fun badOriginAndAnUnproductiveReaderCannotProducePartialJavascript() {
        val config = AfirmaJavascriptShimConfiguration(
            MiniAppletBridgeMode.FUNCTIONAL, false, AfirmaShimCompatibilityFlags(), "https://sede.example",
        )
        var opened = false
        assertThrows(IllegalArgumentException::class.java) {
            AfirmaJavascriptShimAssembler.readAndAssemble(config.copy(staBatchOrigin = "https://sede.example:")) {
                opened = true
                StringReader("incomplete")
            }
        }
        assertFalse(opened)
        var calls = 0
        var closed = false
        val zero = object : Reader() {
            override fun read(dst: CharArray, off: Int, len: Int): Int = if (calls++ == 0) 0 else -1
            override fun close() { closed = true }
        }
        assertThrows(IllegalStateException::class.java) {
            AfirmaJavascriptShimAssembler.readAndAssemble(config) { zero }
        }
        assertTrue(closed)
        assertEquals(1, calls)
        assertThrows(CharacterCodingException::class.java) {
            AfirmaJavascriptShim.strictUtf8Reader(byteArrayOf(0xc3.toByte()).inputStream()).use { it.readText() }
        }
    }
}
