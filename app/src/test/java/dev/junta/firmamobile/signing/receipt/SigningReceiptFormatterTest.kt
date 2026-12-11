package dev.junta.firmamobile.signing.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Locale

class SigningReceiptFormatterTest {

    private val sampleSha256Lower =
        "a3f19c0b4e7d2a85f10c6b39d4e8a712c5b90e4f2a6d8c13e7b54a90d2c8f614"
    private val sampleSha256Upper = sampleSha256Lower.uppercase(Locale.ROOT)
    private val sampleSha256Prefix16 = sampleSha256Upper.take(16)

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
    fun signingReceiptData_toStringRedactsPii() {
        val data = sampleReceipt()
        val rendered = data.toString()

        assertFalse(rendered.contains(data.signerCommonName))
        assertFalse(rendered.contains(data.signerIdentifier))
        assertFalse(rendered.contains(data.certificateSerialHex))
        assertFalse(rendered.contains(data.documentName))
        assertFalse(rendered.contains(data.signedFileName))
        assertFalse(rendered.contains(data.originDomain!!))
        assertFalse(rendered.contains(data.verificationSummary!!))
        assertFalse(rendered.contains(sampleSha256Lower))
        assertFalse(rendered.contains(sampleSha256Upper))

        assertTrue(rendered.contains("[REDACTED]"))
        assertTrue(rendered.contains("signatureFormat=PAdES"))
        assertTrue(rendered.contains("signedAtUtcIso=2026-12-11T12:34:56Z"))
        assertTrue(rendered.contains("sha256Prefix=A3F19C0B"))
    }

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
    fun localization_supportsEsEnRuAndHonestDefaultVerificationText() {
        val es = SigningReceiptStrings.forLocale(SigningReceiptLocale.ES)
        val en = SigningReceiptStrings.forLocale(SigningReceiptLocale.EN)
        val ru = SigningReceiptStrings.forLocale(SigningReceiptLocale.RU)

        assertEquals("Justificante de firma electrónica", es.title)
        assertEquals("Electronic Signature Receipt", en.title)
        assertEquals("Подтверждение электронной подписи", ru.title)

        assertTrue(es.verificationDefault.contains("Resumen local"))
        assertTrue(es.verificationDefault.contains("No constituye una verificación criptográfica"))
        assertTrue(en.verificationDefault.contains("Local summary"))
        assertTrue(en.verificationDefault.contains("Not an independent cryptographic"))
        assertTrue(ru.verificationDefault.contains("Локальная сводка"))
        assertTrue(ru.verificationDefault.contains("Не является независимой криптографической"))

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
    fun formatPlainText_localizesAllThreeLanguagesAndUsesHonestDefaultWhenBlank() {
        val localOnly = sampleReceipt(originDomain = null, verificationSummary = "   ")

        val textEs = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.ES)
        val textEn = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.EN)
        val textRu = SigningReceiptFormatter.formatPlainText(localOnly, SigningReceiptLocale.RU)

        assertTrue(textEs.contains("Justificante de firma electrónica"))
        assertTrue(textEs.contains("Firma local en dispositivo"))
        assertTrue(textEs.contains("Número de serie: 4A:1F:9C:02:8E"))
        assertTrue(textEs.contains(SigningReceiptStrings.forLocale(SigningReceiptLocale.ES).verificationDefault))

        assertTrue(textEn.contains("Electronic Signature Receipt"))
        assertTrue(textEn.contains("Local on-device signing"))
        assertTrue(textEn.contains("Certificate serial: 4A:1F:9C:02:8E"))
        assertTrue(textEn.contains(SigningReceiptStrings.forLocale(SigningReceiptLocale.EN).verificationDefault))

        assertTrue(textRu.contains("Подтверждение электронной подписи"))
        assertTrue(textRu.contains("Локальная подпись на устройстве"))
        assertTrue(textRu.contains("Серийный номер: 4A:1F:9C:02:8E"))
        assertTrue(textRu.contains(SigningReceiptStrings.forLocale(SigningReceiptLocale.RU).verificationDefault))

        val expectedPayload = SigningReceiptFormatter.formatVerificationPayload(localOnly)
        assertTrue(textEs.contains(expectedPayload))
        assertTrue(textEn.contains(expectedPayload))
        assertTrue(textRu.contains(expectedPayload))
    }

    @Test
    fun formatVerificationPayload_redactsPiiAndIsLocaleIndependent() {
        val data = sampleReceipt(signatureFormat = "pades", originDomain = "SEDE.JUNTADEANDALUCIA.ES")
        val expected = "JFM-RECEIPT|v1|fmt=PADES|ts=2026-12-11T12:34:56Z|sha256=$sampleSha256Prefix16"

        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val trPayload = SigningReceiptFormatter.formatVerificationPayload(data)
            Locale.setDefault(Locale.US)
            val usPayload = SigningReceiptFormatter.formatVerificationPayload(data)

            assertEquals(expected, trPayload)
            assertEquals(expected, usPayload)
            assertFalse(trPayload.contains(data.signerIdentifier))
            assertFalse(trPayload.contains("4A1F9C028E"))
            assertFalse(trPayload.contains("sede.juntadeandalucia.es"))
            assertFalse(trPayload.contains(sampleSha256Upper))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun formatFullExportPayload_includesFullMetadataAndEscapesDelimiters() {
        val data = sampleReceipt(
            signatureFormat = "pades",
            signerIdentifier = "ID|fake=1%20\r\n\u202E",
            originDomain = "SEDE.JUNTADEANDALUCIA.ES",
        )
        val payload = SigningReceiptFormatter.formatFullExportPayload(data)
        val expected = "JFM-RECEIPT|v1|fmt=PADES|ts=2026-12-11T12:34:56Z|sha256=$sampleSha256Upper|" +
            "serial=4A1F9C028E|id=ID%7Cfake%3D1%2520|origin=sede.juntadeandalucia.es"

        assertEquals(expected, payload)
        val parts = payload.split('|')
        assertEquals(8, parts.size)
        assertFalse(payload.contains('\r'))
        assertFalse(payload.contains('\n'))
        assertFalse(payload.contains('\u202E'))
    }

    @Test
    fun validator_validatesUtcTimestampAndHostOnlyOriginDomain() {
        assertEquals(
            "2026-12-11T12:34:56Z",
            SigningReceiptValidator.validateUtcTimestamp("2026-12-11T12:34:56Z"),
        )
        assertEquals(
            "sede.juntadeandalucia.es",
            SigningReceiptValidator.validateOriginDomain("SEDE.JUNTADEANDALUCIA.ES"),
        )
        assertNull(SigningReceiptValidator.validateOriginDomain("   "))
        assertNull(SigningReceiptValidator.validateOriginDomain(null))

        val invalidTimestamps = listOf(
            "",
            "not-a-timestamp",
            "2026-12-11",
            "2026-12-11T12:34:56+02:00",
            "2026-12-11T12:34:56Z\r\n",
        )
        invalidTimestamps.forEach { badTs ->
            try {
                SigningReceiptValidator.validateUtcTimestamp(badTs)
                fail("Expected IllegalArgumentException for timestamp: '$badTs'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        val invalidOrigins = listOf(
            "https://sede.juntadeandalucia.es",
            "user:pass@sede.juntadeandalucia.es",
            "user@sede.juntadeandalucia.es",
            "sede.juntadeandalucia.es/tramites",
            "sede.juntadeandalucia.es?token=secret",
            "sede.juntadeandalucia.es#frag",
            "sede.juntadeandalucia.es:443",
            "portal.example.es|admin=true",
            "localhost",
            "-bad.example.es",
        )
        invalidOrigins.forEach { badOrigin ->
            try {
                SigningReceiptValidator.validateOriginDomain(badOrigin)
                fail("Expected IllegalArgumentException for originDomain: '$badOrigin'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun pdfGenerator_validatesDataBeforePageCreationAndWritesNoPartialOutput() {
        val invalidCases = listOf(
            sampleReceipt(sha256Hex = "not-a-valid-sha256"),
            sampleReceipt(signedAtUtcIso = "not-a-timestamp"),
            sampleReceipt(originDomain = "https://user:pass@sede.example.es/path?q=1"),
        )
        invalidCases.forEach { invalidData ->
            val output = ByteArrayOutputStream()
            try {
                SigningReceiptPdfGenerator.generate(
                    data = invalidData,
                    locale = SigningReceiptLocale.ES,
                    outputStream = output,
                )
                fail("Expected IllegalArgumentException before PDF page creation")
            } catch (_: IllegalArgumentException) {
                assertEquals(0, output.size())
            }
        }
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
