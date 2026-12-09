package dev.junta.firmamobile.browser.download

import java.nio.charset.Charset
import java.text.Normalizer
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Astra10SpanishFileNamePropertyTest {
    @Test fun commonPortalReceiptHeadersRetainTheirActualDisplayNames() {
        // Representative portal-style fixtures; no network or real receipt data.
        val receipts = mapOf(
            "attachment; filename=\"justificante_AEAT.pdf\"; \t" to "justificante_AEAT.pdf",
            "attachment; filename = vida laboral Seguridad Social.pdf \t; size=24" to
                "vida laboral Seguridad Social.pdf",
            "inline; filename=legacy.pdf; filename*=\"uTf-8''DGT%20notificaci%C3%B3n.pdf\"" to "DGT notificación.pdf",
            "attachment; filename = SEPE resolución de prestación.pdf" to "SEPE resolución de prestación.pdf",
            "attachment; FILENAME*=\"iso-8859-1'ca'sol%B7licitud%20resoluci%F3.csig\";" to
                "sol·licitud resolució.csig",
            "attachment; filename = Euskadi egiaztagiri elektronikoa.xsig;" to "Euskadi egiaztagiri elektronikoa.xsig",
            "attachment; filename=Xunta xustificante de presentación.xml;" to
                "Xunta xustificante de presentación.xml",
            "attachment; filename=sol·licitud signada.pdf;" to "sol·licitud signada.pdf",
        )
        receipts.forEach { (header, expected) -> assertEquals(header, expected, parse(header)) }
    }

    @Test fun compatibilityDoesNotAcceptBrokenHeadersOrShadowParameters() {
        val malformed = listOf(
            "filename=recibo.pdf;;", "filename=recibo.pdf; ;", "filename=un recibo.pdf; FILENAME=x",
            "filename=un recibo.pdf; x=1; X=2;", "filename=dos, nombres.pdf;", "filename=dos=partes.pdf",
            "filename=x/y.pdf;", "filename=x\\y.pdf;", "filename=dos\tnombres.pdf;", "filename=recibo\r\n.pdf;",
            "filename=recibo\u202e nuevo.pdf;", "x=valor no válido; filename=recibo.pdf", "filename=\"abierto;",
        )
        malformed.forEach { assertNull(it, parse("attachment; $it")) }
        val broken = listOf("utf-8''%C3", "utf-8''%ZZ", "utf-16''%61", "utf-8''%20\\a", "utf-8''plain.pdf")
        broken.forEach { value ->
            assertNull(value, parse("attachment; filename*=\"$value\";"))
            val fallback = "attachment; filename=con acento ñ.pdf; filename*=\"$value\";"
            assertEquals(value, "con acento ñ.pdf", parse(fallback))
        }
    }

    @Test fun filenameBudgetKeepsWholeCharactersAndTrueReceiptSuffix() {
        for (extension in receiptExtensions) {
            val budget = BYTE_LIMIT - extension.length
            for (size in (budget - 5)..(budget + 5)) {
                val prefix = "a".repeat(size)
                val result = DownloadFileName.safe("${prefix}ñ📄$extension")
                assertTrue(result, result.endsWith(extension))
                assertTrue(result, result.toByteArray().size <= BYTE_LIMIT)
                assertEquals(result, result.toByteArray().decodeToString(throwOnInvalidSequence = true))
                assertFalse(result.contains('\uFFFD'))
            }
        }
    }

    @Test fun seededPortalFilenamesPreserveNamesAndRemainSafeAcrossHeaderDialects() {
        val rng = Random(62_010_005)
        repeat(720) { index ->
            val ext = receiptExtensions.random(rng)
            val words = List(rng.nextInt(1, 140)) { syllables.random(rng) }.joinToString("")
            val name = "Justificante ${words}1$ext"
            val charset = if (rng.nextBoolean()) Charsets.UTF_8 else Charsets.ISO_8859_1
            val expected = Normalizer.normalize(name, Normalizer.Form.NFC)
            val header = when (index % 3) {
                0 -> "inline ; fiLENAme = $name ; size=1;"
                1 -> "attachment; filename=\"$name\";"
                else -> "attachment; filename=legacy.pdf; filename*=\"${charset.name()}'es'${encode(name, charset)}\";"
            }
            val actual = requireNotNull(parse(header)) { "case $index" }
            if (expected.toByteArray().size <= BYTE_LIMIT) assertEquals(expected, actual)
            assertTrue(actual.endsWith(ext))
            assertSafe(actual)
            val hazardous = riskMarkers.random(rng) + name + listOf(".apk", ".exe", ".html", "").random(rng)
            val encoded = encode(hazardous, Charsets.UTF_8)
            val guarded = parse("attachment; filename*=\"utf-8''$encoded\";")
            assertNotNull(guarded)
            val safeName = requireNotNull(guarded)
            assertTrue(safeName.endsWith(if (hazardous.endsWith(ext)) ext else ".bin"))
            assertSafe(safeName)
        }
    }

    private fun assertSafe(value: String) {
        assertTrue(value.toByteArray().size in 1..BYTE_LIMIT)
        assertEquals(value, DownloadFileName.safe(value))
        assertTrue(Normalizer.isNormalized(value, Normalizer.Form.NFC))
        assertFalse(value.any { it.isISOControl() || it in "/\\:*?\"<>|\u202e\u2066\u2028" })
        assertFalse(value.startsWith('.'))
        val parts = value.uppercase().split('.')
        assertFalse(parts.any { it in setOf("CON", "PRN", "AUX", "NUL", "COM1", "LPT1") })
        assertFalse(parts.drop(1).any { it in setOf("APK", "EXE", "HTML") })
    }

    private fun parse(header: String) = DownloadFileName.fromContentDisposition(header)

    private fun encode(value: String, charset: Charset) = buildString {
        for (byte in value.toByteArray(charset)) {
            val code = byte.toInt() and 255
            append('%').append(HEX[code ushr 4]).append(HEX[code and 15])
        }
    }

    private companion object {
        const val BYTE_LIMIT = 180
        const val HEX = "0123456789ABCDEF"
        val receiptExtensions = listOf(".pdf", ".xsig", ".csig", ".xml")
        val syllables = listOf("ñ", "á", "é", "í", "ó", "ú", "ü", "ç", "·", "lab", "12", " ", "_", "-")
        val riskMarkers = listOf("../", "\\", "CON.", "COM1.", "LPT1.", "\u202e", "\u2066", "\u0000", "\u2028", "AUX.")
    }
}
