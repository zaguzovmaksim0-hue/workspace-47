package dev.junta.firmamobile

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.browser.BrowserUserAgentPolicy
import dev.junta.firmamobile.browser.ContactLinkPolicy
import dev.junta.firmamobile.browser.UploadAcceptTypes
import dev.junta.firmamobile.network.BundledIntermediates
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android URI/X.509 providers; no Activity launch, network, user certificate or clock dependency. */
@RunWith(AndroidJUnit4::class)
class SpainBrowserContactAndChooserInstrumentedTest {
    @Test
    fun spanishContactsStaySingleDestinations() {
        val random = Random(FIXED_SEED)
        repeat(SAMPLE_COUNT) {
            val suffix = List(SUFFIX_SIZE) { random.nextInt(DIGIT_COUNT) }.joinToString("")
            val number = requireNotNull(ContactLinkPolicy.parse("tel:+34 600 $suffix"))
            assertEquals("+34600$suffix", Uri.parse(number.uri).schemeSpecificPart)
        }
        val mail = requireNotNull(ContactLinkPolicy.parse("mailto:soporte@sede.gob.es?subject=Cita%20previa"))
        assertEquals("Cita previa", mail.subject)
        assertEquals("mailto:soporte@sede.gob.es?subject=Cita%20previa", mail.uri)
        listOf("tel:?", "mailto:ayuda@example.invalid?subject=uno%0Ados", "mailto:a@b.invalid?cc=c")
            .forEach { assertNull(ContactLinkPolicy.parse(it)) }
    }

    @Test
    fun desktopModeKeepsChromiumVersionAndChooserDoesNotHideSignedReceipts() {
        val ua = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/145.0.0.0 Mobile Safari/537.36"
        val desktop = BrowserUserAgentPolicy.desktop(ua)
        assertTrue(desktop.contains("Chrome/145.0.0.0"))
        assertFalse(desktop.contains("Android"))
        assertFalse(desktop.contains("Mobile"))
        assertEquals(desktop, BrowserUserAgentPolicy.desktop(desktop))
        assertEquals(listOf("application/pdf"), UploadAcceptTypes.resolve(arrayOf(".pdf")))
        val signatureMime = "application/pkcs7-signature"
        assertEquals(listOf(signatureMime), UploadAcceptTypes.resolve(arrayOf(signatureMime)))
        listOf(".xsig", ".csig", ".pdf,.xsig,.csig").forEach {
            // Providers can report different MIME types for signed files: leave the document picker unrestricted.
            assertTrue(UploadAcceptTypes.resolve(arrayOf(it)).isEmpty())
        }
    }

    @Test
    fun androidProviderLoadsEveryBundledIntermediateAsAnX509Ca() {
        val factory = CertificateFactory.getInstance("X.509")
        val certificates = BundledIntermediates.certificates
        assertTrue(certificates.isNotEmpty())
        for (certificate in certificates) {
            val decoded = certificate.encoded.inputStream().use { factory.generateCertificate(it) as X509Certificate }
            assertArrayEquals(certificate.encoded, decoded.encoded)
            assertTrue(decoded.basicConstraints >= 0)
            assertTrue(decoded.keyUsage?.getOrNull(5) == true)
            assertTrue(decoded.notAfter.after(decoded.notBefore))
            val pem = "-----BEGIN CERTIFICATE-----\n" +
                java.util.Base64.getEncoder().encodeToString(decoded.encoded) + "\n-----END CERTIFICATE-----"
            assertEquals(decoded, BundledIntermediates.parsePinnedCertificate("\n\r\t$pem\n "))
            assertNull(BundledIntermediates.parsePinnedCertificate("$pem\n$pem"))
        }
    }

    private companion object {
        const val FIXED_SEED = 20261207
        const val SAMPLE_COUNT = 16
        const val SUFFIX_SIZE = 6
        const val DIGIT_COUNT = 10
    }
}
