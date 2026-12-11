package dev.junta.firmamobile.signing.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

class SigningReceiptModelsTest {

    private val sampleSha256Lower =
        "a3f19c0b4e7d2a85f10c6b39d4e8a712c5b90e4f2a6d8c13e7b54a90d2c8f614"
    private val sampleSha256Upper = sampleSha256Lower.uppercase(Locale.ROOT)

    private fun sampleReceipt(): SigningReceiptData = SigningReceiptData(
        documentName = "contrato_alquiler.pdf",
        signedFileName = "contrato_alquiler_signed.pdf",
        sha256Hex = sampleSha256Lower,
        signerCommonName = "GARCIA LOPEZ MARIA - 12345678Z",
        signerIdentifier = "IDCES-12345678Z",
        issuerName = "AC FNMT Usuarios",
        certificateSerialHex = "0x4a:1f:9c:02:8e",
        signedAtUtcIso = "2026-12-11T12:34:56Z",
        signatureFormat = "PAdES",
        originDomain = "sede.juntadeandalucia.es",
        verificationSummary = "Valid cryptographic signature",
    )

    @Test
    fun toString_redactsAllSensitiveFieldsAndNormalizesSafeMetadata() {
        val data = sampleReceipt().copy(signedAtUtcIso = " 2026-12-11T12:34:56.000Z ")
        val rendered = data.toString()

        assertFalse(rendered.contains(data.documentName))
        assertFalse(rendered.contains(data.signedFileName))
        assertFalse(rendered.contains(data.signerCommonName))
        assertFalse(rendered.contains(data.signerIdentifier))
        assertFalse(rendered.contains(data.issuerName))
        assertFalse(rendered.contains(data.certificateSerialHex))
        assertFalse(rendered.contains(data.originDomain!!))
        assertFalse(rendered.contains(data.verificationSummary!!))
        assertFalse(rendered.contains(sampleSha256Lower))
        assertFalse(rendered.contains(sampleSha256Upper))

        assertTrue(rendered.contains("documentName=[REDACTED]"))
        assertTrue(rendered.contains("signedFileName=[REDACTED]"))
        assertTrue(rendered.contains("sha256Prefix=A3F19C0B"))
        assertTrue(rendered.contains("signerCommonName=[REDACTED]"))
        assertTrue(rendered.contains("signerIdentifier=[REDACTED]"))
        assertTrue(rendered.contains("issuerName=[REDACTED]"))
        assertTrue(rendered.contains("certificateSerialHex=[REDACTED]"))
        assertTrue(rendered.contains("signedAtUtcIso=2026-12-11T12:34:56Z"))
        assertTrue(rendered.contains("signatureFormat=PAdES"))
        assertTrue(rendered.contains("originDomain=[REDACTED]"))
        assertTrue(rendered.contains("verificationSummary=[REDACTED]"))
    }

    @Test
    fun toString_failsClosedAndRedactsInvalidFields() {
        val hostileTimestamp = "2026-12-11T12:34:56+02:00\r\nPII-LEAK"
        val hostileDigest = "secret-not-a-sha256-digest"
        val hostileFormat = "PAdES\nInjected=Secret"
        val data = sampleReceipt().copy(
            sha256Hex = hostileDigest,
            signedAtUtcIso = hostileTimestamp,
            signatureFormat = hostileFormat,
        )

        val rendered = data.toString()

        assertTrue(rendered.contains("sha256Prefix=[REDACTED]"))
        assertTrue(rendered.contains("signedAtUtcIso=[REDACTED]"))
        assertTrue(rendered.contains("signatureFormat=[REDACTED]"))
        assertFalse(rendered.contains("PII-LEAK"))
        assertFalse(rendered.contains(hostileDigest))
        assertFalse(rendered.contains("Injected=Secret"))
    }

    @Test
    fun toString_redactsOversizedOrBlankSignatureFormat() {
        val oversized = sampleReceipt().copy(signatureFormat = "A".repeat(25)).toString()
        val blank = sampleReceipt().copy(signatureFormat = "   ").toString()

        assertTrue(oversized.contains("signatureFormat=[REDACTED]"))
        assertTrue(blank.contains("signatureFormat=[REDACTED]"))
    }

    @Test
    fun validateUtcTimestamp_acceptsValidUtcAndRejectsInvalidOrControlChars() {
        assertEquals(
            "2026-12-11T12:34:56Z",
            SigningReceiptValidator.validateUtcTimestamp(" 2026-12-11T12:34:56.000Z "),
        )
        assertEquals(
            "2026-12-11T12:34:56.123Z",
            SigningReceiptValidator.validateUtcTimestamp("2026-12-11T12:34:56.123Z"),
        )

        val invalidInputs = listOf(
            "",
            "   ",
            "2026-12-11",
            "2026-12-11T12:34:56+02:00",
            "2026-12-11T12:34:56-05:00",
            "2026-12-11T12:34:56Z\n",
            "2026-12-11T12:34:56Z\t",
            "2026-12-11T12:34:56\u202EZ",
            "2026-12-11T12:34:56\u0000Z",
        )
        invalidInputs.forEach { bad ->
            try {
                SigningReceiptValidator.validateUtcTimestamp(bad)
                fail("Expected IllegalArgumentException for timestamp: '$bad'")
            } catch (_: IllegalArgumentException) {
                // expected fail-closed rejection
            }
        }
    }

    @Test
    fun validateReceiptData_normalizesValidFieldsAndFailsClosedOnInvalidFields() {
        val base = sampleReceipt()
        val valid = SigningReceiptValidator.validateReceiptData(
            base.copy(
                signedAtUtcIso = "2026-12-11T12:34:56.000Z",
                originDomain = "SEDE.JUNTADEANDALUCIA.ES",
            ),
        )
        assertEquals(sampleSha256Upper, valid.sha256Hex)
        assertEquals("2026-12-11T12:34:56Z", valid.signedAtUtcIso)
        assertEquals("sede.juntadeandalucia.es", valid.originDomain)

        val invalidCases = listOf(
            base.copy(sha256Hex = "invalid"),
            base.copy(signedAtUtcIso = "2026-12-11T12:34:56+01:00"),
            base.copy(signedAtUtcIso = "2026-12-11T12:34:56Z\r\n"),
            base.copy(originDomain = "https://sede.juntadeandalucia.es"),
            base.copy(originDomain = "sede.juntadeandalucia.es/path"),
            base.copy(originDomain = "sede.juntadeandalucia.es\n"),
        )
        invalidCases.forEach { invalidData ->
            try {
                SigningReceiptValidator.validateReceiptData(invalidData)
                fail("Expected IllegalArgumentException for invalid receipt data")
            } catch (_: IllegalArgumentException) {
                // expected fail-closed rejection
            }
        }
    }
}
