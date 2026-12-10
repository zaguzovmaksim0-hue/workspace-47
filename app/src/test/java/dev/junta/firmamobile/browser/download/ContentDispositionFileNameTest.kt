package dev.junta.firmamobile.browser.download

import java.nio.charset.Charset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentDispositionFileNameTest {
    @Test
    fun nullBlankControlCharactersAndOverlongHeadersReturnNull() {
        assertNull(ContentDispositionFileName.parse(null))
        assertNull(ContentDispositionFileName.parse(""))
        assertNull(ContentDispositionFileName.parse("   \t  "))
        assertNull(ContentDispositionFileName.parse("attachment"))
        assertNull(ContentDispositionFileName.parse("; filename=report.pdf"))
        assertNull(ContentDispositionFileName.parse("attach ment; filename=report.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; filename=report.pdf;;"))

        val forbiddenControls = listOf('\u0000', '\u0007', '\n', '\r', '\u001f', '\u007f', '\u0085')
        for (control in forbiddenControls) {
            assertNull(
                "Control 0x${control.code.toString(16)} must be rejected",
                ContentDispositionFileName.parse("attachment; filename=\"a${control}b.pdf\""),
            )
            assertNull(
                "Header control 0x${control.code.toString(16)} must be rejected",
                ContentDispositionFileName.parse("attachment; filename=report.pdf$control"),
            )
        }

        val prefix = "attachment; filename="
        val exactMax = prefix + "a".repeat(16_384 - prefix.length)
        assertEquals("a".repeat(16_384 - prefix.length), ContentDispositionFileName.parse(exactMax))
        val overMax = prefix + "a".repeat(16_385 - prefix.length)
        assertNull(ContentDispositionFileName.parse(overMax))
    }

    @Test
    fun quotedStringsEscapesTabsTrailingSemicolonAndBareFilenames() {
        assertEquals(
            "receipt.pdf",
            ContentDispositionFileName.parse("  attachment ; filename = receipt.pdf ; \t "),
        )
        assertEquals(
            "a\"b\\c;d.pdf",
            ContentDispositionFileName.parse("inline; x=\"1;2\"; filename=\"a\\\"b\\\\c;d.pdf\""),
        )
        assertEquals(
            "spaced name.pdf",
            ContentDispositionFileName.parse("attachment; filename=\"spaced\tname.pdf\""),
        )
        assertEquals(
            "Resolución Nº 12 · 2026.pdf",
            ContentDispositionFileName.parse("attachment; filename=Resolución Nº 12 · 2026.pdf   "),
        )
        assertNull(ContentDispositionFileName.parse("attachment; filename=\"   \t  \""))
        assertNull(ContentDispositionFileName.parse("attachment; filename=tab\tinside.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; filename=dir/file.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; filename=dir\\file.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; other=two words; filename=ok.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; filename=a.pdf; FILENAME=b.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; foo=1; FOO=2; filename=a.pdf"))
    }

    @Test
    fun rfc5987ExtendedValuesTakePrecedenceAndFallBackWhenMalformed() {
        assertEquals(
            "justificante+2026 áéíóúñ.pdf",
            ContentDispositionFileName.parse(
                "attachment; filename=legacy.pdf; " +
                    "filename*=UTF-8'es-ES'justificante+2026%20%C3%A1%C3%A9%C3%AD%C3%B3%C3%BA%C3%B1.pdf",
            ),
        )
        assertEquals(
            "resolución.pdf",
            ContentDispositionFileName.parse(
                "INLINE; FILENAME*=iso-8859-1''resoluci%F3n.pdf; filename=legacy.pdf",
            ),
        )
        assertEquals(
            "portal file.pdf",
            ContentDispositionFileName.parse("attachment; filename*=\"UTF-8''portal%20file.pdf\""),
        )
        // Quoted ext-value without '%' is rejected and falls back to legacy filename.
        assertEquals(
            "legacy.pdf",
            ContentDispositionFileName.parse(
                "attachment; filename=legacy.pdf; filename*=\"UTF-8''plain.pdf\"",
            ),
        )
        assertNull(ContentDispositionFileName.parse("attachment; filename*=\"UTF-8''plain.pdf\""))

        val invalidExtended = listOf(
            "UTF-16''file.pdf",
            "UTF-8''%ZZ.pdf",
            "UTF-8''%C3.pdf",
            "UTF-8''%C0%AF.pdf",
            "UTF-8''%ED%A0%80.pdf",
            "UTF-8''%20%20",
            "UTF-8''",
            "UTF-8'bad_lang'file.pdf",
            "UTF-8''a%2",
        )
        for (bad in invalidExtended) {
            assertEquals(
                "Malformed $bad must fall back to legacy filename",
                "fallback.pdf",
                ContentDispositionFileName.parse("attachment; filename=fallback.pdf; filename*=$bad"),
            )
            assertNull(
                "Malformed $bad without legacy filename must return null",
                ContentDispositionFileName.parse("attachment; filename*=$bad"),
            )
        }
    }

    @Test
    fun traversalBackslashesAndPercentEncodedControlsAreNeutralizedByDownloadFileName() {
        val rawQuotedTraversal = ContentDispositionFileName.parse(
            "attachment; filename=\"../../etc\\\\passwd.pdf\"",
        )
        assertEquals("../../etc\\passwd.pdf", rawQuotedTraversal)
        val safeQuoted = DownloadFileName.safe(rawQuotedTraversal)
        assertFalse(safeQuoted.contains('/'))
        assertFalse(safeQuoted.contains('\\'))
        assertFalse(safeQuoted.startsWith('.'))
        assertTrue(safeQuoted.endsWith(".pdf"))

        val rawPercentControl = ContentDispositionFileName.parse(
            "attachment; filename*=UTF-8''..%2F..%5Cdoc%00%0A.pdf",
        )
        assertNotNull(rawPercentControl)
        val safePercent = checkNotNull(
            DownloadFileName.fromContentDisposition(
                "attachment; filename*=UTF-8''..%2F..%5Cdoc%00%0A.pdf",
            ),
        )
        assertFalse(safePercent.any { it.isISOControl() || it == '/' || it == '\\' })
        assertFalse(safePercent.startsWith('.'))
        assertTrue(safePercent.endsWith(".pdf"))
    }

    @Test
    fun seededPropertyExtendedRoundTripAndAdversarialFuzzing() {
        val rng = Random(13010)
        val utf8Alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+-_.áéíóúñüç "
        val latin1Alphabet = "abcdefghijklmnopqrstuvwxyz0123456789+-_.áéíóúñüç "
        val dispositions = listOf("attachment", "INLINE", "form-data", "Attachment")

        repeat(200) { index ->
            val useUtf8 = rng.nextBoolean()
            val charset = if (useUtf8) Charsets.UTF_8 else Charsets.ISO_8859_1
            val alphabet = if (useUtf8) utf8Alphabet else latin1Alphabet
            val stem = buildString {
                repeat(rng.nextInt(1, 48)) { append(alphabet[rng.nextInt(alphabet.length)]) }
            }.trim().ifEmpty { "doc$index" }
            val expected = "$stem.pdf"
            val lang = if (rng.nextBoolean()) "es" else ""
            val encoded = "${charset.name()}'$lang'${percentEncode(expected, charset)}"
            val disposition = dispositions[rng.nextInt(dispositions.size)]
            val header = if (rng.nextBoolean()) {
                "$disposition; filename=legacy.pdf; filename*=$encoded"
            } else {
                "$disposition; filename*=$encoded; filename=\"legacy.pdf\""
            }
            assertEquals("case $index", expected, ContentDispositionFileName.parse(header))
        }

        val fuzzChars = "abcXYZ0123;=\"'\\/%.\t\n\r\u0000\u001f\u007f+-_ñ"
        repeat(300) { index ->
            val raw = buildString {
                if (rng.nextBoolean()) append("attachment; ")
                repeat(rng.nextInt(0, 96)) { append(fuzzChars[rng.nextInt(fuzzChars.length)]) }
            }
            val parsed = ContentDispositionFileName.parse(raw)
            val hasForbiddenControl = raw.any { it.isISOControl() && it != '\t' }
            if (hasForbiddenControl || raw.isBlank()) {
                assertNull("fuzz $index must reject control or blank header", parsed)
            } else if (parsed != null) {
                assertTrue("fuzz $index must never return blank", parsed.isNotBlank())
                val safe = DownloadFileName.safe(parsed)
                assertTrue(safe.isNotBlank())
                assertFalse(safe.any { it.isISOControl() || it == '/' || it == '\\' })
                assertFalse(safe.startsWith('.'))
            }
        }
    }

    private fun percentEncode(value: String, charset: Charset): String =
        value.toByteArray(charset).joinToString("") { byte ->
            val unsigned = byte.toInt() and 0xff
            val ch = unsigned.toChar()
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "+-_.") {
                ch.toString()
            } else {
                "%%%02X".format(unsigned)
            }
        }
}
