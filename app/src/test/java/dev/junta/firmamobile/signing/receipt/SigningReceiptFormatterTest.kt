package dev.junta.firmamobile.signing.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

class SigningReceiptFormatterTest {

    private val sampleSha256Lower =
        "a3f19c0b4e7d2a85f10c6b39d4e8a712c5b90e4f2a6d8c13e7b54a90d2c8f614"
    private val sampleSha256Upper = sampleSha256Lower.uppercase(Locale.ROOT)

    private fun sampleReceipt(
        documentName: String = "contrato_alquiler.pdf",
        signedFileName: String = "contrato_alquiler_signed.pdf",
        sha256Hex: String = sampleSha256Lower,
        signerCommonName: String = "GARCIA LOPEZ MARIA - 12345678Z",
        signerIdentifier: String = "IDCES-12345678Z",
        issuerName: String = "AC FNMT Usuarios",
        certificateSerialHex: String = "0x4a:1f:9c:02:8e",
        signedAtUtcIso: String = "2026-12-11T12:34:56Z",
        signatureFormat: String = "PAdES",
        originDomain: String? = "sede.juntadeandalucia.es",
        verificationSummary: String? = "Valid cryptographic signature",
    ): SigningReceiptData = SigningReceiptData(
        documentName = documentName,
        signedFileName = signedFileName,
        sha256Hex = sha256Hex,
        signerCommonName = signerCommonName,
        signerIdentifier = signerIdentifier,
        issuerName = issuerName,
        certificateSerialHex = certificateSerialHex,
        signedAtUtcIso = signedAtUtcIso,
        signatureFormat = signatureFormat,
        originDomain = originDomain,
        verificationSummary = verificationSummary,
    )

    @Test
    fun normalizeSha256Hex_acceptsLowercaseAndSeparators() {
        val withSeparators = sampleSha256Lower.chunked(2).joinToString(separator = ":")
        val withSpacesAndHyphens = "  ${sampleSha256Lower.chunked(8).joinToString(separator = " - ")} \n"

        assertEquals(sampleSha256Upper, SigningReceiptFormatter.normalizeSha256Hex(sampleSha256Lower))
        assertEquals(sampleSha256Upper, SigningReceiptFormatter.normalizeSha256Hex(withSeparators))
        assertEquals(sampleSha256Upper, SigningReceiptFormatter.normalizeSha256Hex(withSpacesAndHyphens))
    }

    @Test
    fun normalizeSha256Hex_rejectsInvalidLengthOrNonHex() {
        val invalidInputs = listOf(
            "",
            "abc123",
            sampleSha256Lower.dropLast(1),
            sampleSha256Lower + "0",
            "g" + sampleSha256Lower.drop(1),
        )
        invalidInputs.forEach { invalid ->
            try {
                SigningReceiptFormatter.normalizeSha256Hex(invalid)
                fail("Expected IllegalArgumentException for input: '$invalid'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun formatSha256GroupedAndLines_producesBalancedUppercaseBlocks() {
        val grouped = SigningReceiptFormatter.formatSha256Grouped(sampleSha256Lower)
        assertEquals(
            "A3F19C0B 4E7D2A85 F10C6B39 D4E8A712 C5B90E4F 2A6D8C13 E7B54A90 D2C8F614",
            grouped,
        )

        val lines = SigningReceiptFormatter.formatSha256Lines(sampleSha256Lower)
        assertEquals(2, lines.size)
        assertEquals("A3F19C0B 4E7D2A85 F10C6B39 D4E8A712", lines[0])
        assertEquals("C5B90E4F 2A6D8C13 E7B54A90 D2C8F614", lines[1])
    }

    @Test
    fun buildSafeFileName_formatsNormalNameAndStripsExtension() {
        val fileName = SigningReceiptFormatter.buildSafeFileName(sampleReceipt())
        assertEquals("Justificante_contrato_alquiler_2026-12-11.pdf", fileName)
    }

    @Test
    fun buildSafeFileName_stripsPathTraversalAndSeparators() {
        val cases = listOf(
            "../../etc/passwd" to "Justificante_passwd_2026-12-11.pdf",
            "..\\..\\Windows\\System32\\cmd.exe" to "Justificante_cmd_2026-12-11.pdf",
            "/var/tmp/../secret/informe.pdf" to "Justificante_informe_2026-12-11.pdf",
            "../../../" to "Justificante_documento_2026-12-11.pdf",
            ".." to "Justificante_documento_2026-12-11.pdf",
        )
        cases.forEach { (raw, expected) ->
            val actual = SigningReceiptFormatter.buildSafeFileName(raw, "2026-12-11T08:00:00Z")
            assertEquals(expected, actual)
            assertFalse(actual.contains('/'))
            assertFalse(actual.contains('\\'))
            assertFalse(actual.contains(".."))
        }
    }

    @Test
    fun buildSafeFileName_stripsControlCharsBidiAndNormalizesDiacritics() {
        val hostile = "Solicitud\u0000 subvención\u202E\r\n\t 2026!.pdf"
        val actual = SigningReceiptFormatter.buildSafeFileName(hostile, "2026-12-11T23:59:59Z")

        assertEquals("Justificante_Solicitud_subvencion_2026_2026-12-11.pdf", actual)
        assertTrue(actual.none { Character.isISOControl(it) })
        assertFalse(actual.contains('\u202E'))
    }

    @Test
    fun buildSafeFileName_guardsReservedDeviceNamesAndBoundsLength() {
        assertEquals(
            "Justificante_doc_CON_2026-12-11.pdf",
            SigningReceiptFormatter.buildSafeFileName("CON.pdf", "2026-12-11T10:00:00Z"),
        )
        assertEquals(
            "Justificante_doc_nul_2026-12-11.pdf",
            SigningReceiptFormatter.buildSafeFileName("nul", "2026-12-11T10:00:00Z"),
        )

        val veryLong = "a".repeat(200) + ".pdf"
        val bounded = SigningReceiptFormatter.buildSafeFileName(veryLong, "2026-12-11T10:00:00Z")
        assertTrue(bounded.startsWith("Justificante_"))
        assertTrue(bounded.endsWith("_2026-12-11.pdf"))
        assertTrue(bounded.length <= "Justificante_".length + 64 + "_2026-12-11.pdf".length)
    }

    @Test
    fun buildSafeFileName_handlesInvalidTimestampGracefully() {
        val actual = SigningReceiptFormatter.buildSafeFileName("acta.pdf", "not-a-timestamp")
        assertEquals("Justificante_acta_unknown-date.pdf", actual)
    }

    @Test
    fun localization_supportsEsEnRuAndFallbacks() {
        val es = SigningReceiptStrings.forLocale(SigningReceiptLocale.ES)
        val en = SigningReceiptStrings.forLocale(SigningReceiptLocale.EN)
        val ru = SigningReceiptStrings.forLocale(SigningReceiptLocale.RU)

        assertEquals("Justificante de firma electrónica", es.title)
        assertEquals("Electronic Signature Receipt", en.title)
        assertEquals("Подтверждение электронной подписи", ru.title)

        assertNotEquals(es.sectionDocument, en.sectionDocument)
        assertNotEquals(en.sectionDocument, ru.sectionDocument)
        assertNotEquals(es.footerNote, ru.footerNote)

        assertEquals(SigningReceiptLocale.ES, SigningReceiptLocale.fromLanguageTag("es-ES"))
        assertEquals(SigningReceiptLocale.RU, SigningReceiptLocale.fromLanguageTag("ru_RU"))
        assertEquals(SigningReceiptLocale.EN, SigningReceiptLocale.fromLanguageTag("en-US"))
        assertEquals(SigningReceiptLocale.EN, SigningReceiptLocale.fromLanguageTag("fr-FR"))
        assertEquals(SigningReceiptLocale.ES, SigningReceiptLocale.fromLocale(Locale.forLanguageTag("es-ES")))
    }

    @Test
    fun formatPlainText_localizesAllThreeLanguagesAndUsesFallbacksForOptionalFields() {
        val localOnly = sampleReceipt(originDomain = null, verificationSummary = "   ")

        val textEs = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.ES)
        val textEn = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.EN)
        val textRu = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.RU)

        assertTrue(textEs.contains("Justificante de firma electrónica"))
        assertTrue(textEs.contains("Firma local en dispositivo"))
        assertTrue(textEs.contains("Número de serie: 4A:1F:9C:02:8E"))

        assertTrue(textEn.contains("Electronic Signature Receipt"))
        assertTrue(textEn.contains("Local on-device signing"))
        assertTrue(textEn.contains("Certificate serial: 4A:1F:9C:02:8E"))

        assertTrue(textRu.contains("Подтверждение электронной подписи"))
        assertTrue(textRu.contains("Локальная подпись на устройстве"))
        assertTrue(textRu.contains("Серийный номер: 4A:1F:9C:02:8E"))

        // All locales include the exact same deterministic audit payload
        val expectedPayload = SigningReceiptFormatter.formatVerificationPayload(localOnly)
        assertTrue(textEs.contains(expectedPayload))
        assertTrue(textEn.contains(expectedPayload))
        assertTrue(textRu.contains(expectedPayload))
    }

    @Test
    fun formatVerificationPayload_isDeterministicAndLocaleIndependent() {
        val data = sampleReceipt(signatureFormat = "pades", originDomain = "SEDE.JUNTADEANDALUCIA.ES")
        val expected =
            "JFM-RECEIPT|v1|fmt=PADES|ts=2026-12-11T12:34:56Z|sha256=$sampleSha256Upper|" +
                "serial=4A1F9C028E|id=IDCES-12345678Z|origin=sede.juntadeandalucia.es"

        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val trPayload = SigningReceiptFormatter.formatVerificationPayload(data)
            Locale.setDefault(Locale.US)
            val usPayload = SigningReceiptFormatter.formatVerificationPayload(data)

            assertEquals(expected, trPayload)
            assertEquals(expected, usPayload)
        } finally {
            Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun formatVerificationPayload_escapesDelimitersAndStripsControls() {
        val injected = sampleReceipt(
            signerIdentifier = "ID|fake=1%20\r\n\u202E",
            originDomain = "portal.example.es|admin=true",
        )
        val payload = SigningReceiptFormatter.formatVerificationPayload(injected)

        // Exact 8 pipe-delimited tokens: prefix, version, fmt, ts, sha256, serial, id, origin
        val parts = payload.split('|')
        assertEquals(8, parts.size)
        assertEquals("id=ID%7Cfake%3D1%2520", parts[6])
        assertEquals("origin=portal.example.es%7Cadmin%3Dtrue", parts[7])
        assertFalse(payload.contains('\r'))
        assertFalse(payload.contains('\n'))
        assertFalse(payload.contains('\u202E'))
    }

    @Test
    fun formatPlainText_sanitizesControlCharsInUntrustedMetadata() {
        val data = sampleReceipt(
            documentName = "doc\r\nInjected: value",
            signerCommonName = "USER\u202ENAME",
        )
        val plain = SigningReceiptFormatter.formatPlainText(data, SigningReceiptLocale.EN)

        assertTrue(plain.contains("Original document: doc Injected: value"))
        assertTrue(plain.contains("Signer: USERNAME"))
        assertFalse(plain.contains('\u202E'))
    }
}
