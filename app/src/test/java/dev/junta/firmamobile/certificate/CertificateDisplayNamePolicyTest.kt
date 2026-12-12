package dev.junta.firmamobile.certificate

import org.junit.Assert.assertEquals
import org.junit.Test

class CertificateDisplayNamePolicyTest {
    @Test fun newFileLabelsRespectLegacyBoundariesWithoutChangingStoredTokens() {
        val exact = "Á".repeat(250) + "🌼.p12"
        for (name in listOf("Ana Pérez.p12", "IDENTIDAD.PFX", exact)) {
            assertEquals(name, CertificateDisplayNamePolicy.selectedFileLabel(name))
        }
        val long = "X".repeat(256) + "🌼"
        assertEquals("X".repeat(256), CertificateDisplayNamePolicy.sanitize(long))
        val displayed = CertificateDisplayNamePolicy.selectedFileLabel(long)
        assertEquals(true, displayed.length <= 256 && displayed.contains("…") && displayed.endsWith("🌼"))
        assertEquals("Ana.pfx", CertificateDisplayNamePolicy.selectedFileLabel("  Ana\u202e\uDFFF.pfx  "))
        assertEquals(STORED_DEFAULT_CERTIFICATE_NAME, CertificateDisplayNamePolicy.selectedFileLabel("\u0085\uD800"))
    }

    @Test fun fallbackPresentationDoesNotChangeTheStoredToken() {
        val stored = CertificateDisplayNamePolicy.sanitize(null)
        assertEquals("Certificado seleccionado", stored)
        assertEquals(stored, CertificateRepository.DEFAULT_DISPLAY_NAME)
        assertEquals(CertificateDisplayName.Default, CertificateDisplayNamePolicy.presentation(stored))
    }
    @Test fun namedValuesAreNotTranslatedOrSanitizedDuringPresentation() {
        for (name in listOf("identity.p12", "  raw name  ", "Unnamed certificate")) {
            assertEquals(CertificateDisplayName.Named(name), CertificateDisplayNamePolicy.presentation(name))
        }
    }
    @Test fun filteringAndStorageLengthAreUnchanged() {
        assertEquals("abc", CertificateDisplayNamePolicy.sanitize("a\nb\u202ec"))
        assertEquals("x".repeat(256), CertificateDisplayNamePolicy.sanitize("x".repeat(300)))
        assertEquals("Certificado seleccionado", CertificateDisplayNamePolicy.sanitize("  "))
    }
}
