package dev.junta.firmamobile.browser.download

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContentDispositionFileNamePropertyTest {
    @Test
    fun rfc8187Utf8FilenamesRoundTripDeterministicallyAndBeatLegacyFallback() {
        val random = Random(13033)
        val dispositions = listOf("attachment", "inline", "ATTACHMENT", "form-data")
        val languages = listOf("", "es", "es-ES", "ca-es")
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789" +
            "áéíóúñüÁÉÍÓÚÑÜ·+_- .()€"

        repeat(120) { index ->
            val name = buildString {
                append('f')
                repeat(random.nextInt(1, 24)) {
                    append(alphabet[random.nextInt(alphabet.length)])
                }
                append(".pdf")
            }
            val encoded = percentEncodeUtf8(name)
            val disp = dispositions[random.nextInt(dispositions.size)]
            val lang = languages[random.nextInt(languages.size)]
            val charset = if (random.nextBoolean()) "UTF-8" else "utf-8"
            val extParam = if (random.nextBoolean()) "filename*" else "FILENAME*"
            val legacyParam = if (random.nextBoolean()) "filename" else "Filename"
            val ows = if (random.nextBoolean()) " \t " else " "
            val tail = if (random.nextBoolean()) "; \t" else ""
            val extValue = "$charset'$lang'$encoded"
            val formattedExt = if (random.nextBoolean() && '%' in extValue) "\"$extValue\"" else extValue
            val header = if (index % 2 == 0) {
                "$ows$disp$ows;$ows$legacyParam=\"legacy-$index.txt\"$ows;$ows$extParam=$formattedExt$tail"
            } else {
                "$disp;$ows$extParam=$formattedExt;$ows$legacyParam=\"legacy-$index.txt\"$tail"
            }

            val parsed = ContentDispositionFileName.parse(header)
            assertEquals("iteration=$index header=$header", name, parsed)
            assertEquals(parsed, ContentDispositionFileName.parse(header))
        }
    }

    @Test
    fun quotedLegacyUnescapesNormalizesTabsAndRejectsControlCharacters() {
        val random = Random(13033)
        val pool = "abcXYZ0129 -_.\t\"\\áñ"
        val forbiddenControls = listOf('\u0000', '\u0007', '\r', '\n', '\u001F', '\u007F', '\u0085', '\u009F')

        repeat(120) { index ->
            val raw = buildString {
                append('d')
                repeat(random.nextInt(1, 20)) { append(pool[random.nextInt(pool.length)]) }
                append('z')
            }
            val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
            val header = "attachment; filename=\"$escaped\""
            assertEquals("iteration=$index", raw.replace('\t', ' '), ContentDispositionFileName.parse(header))

            val ctrl = forbiddenControls[random.nextInt(forbiddenControls.size)]
            val pos = random.nextInt(header.length + 1)
            val poisoned = header.substring(0, pos) + ctrl + header.substring(pos)
            assertNull("control char must be rejected", ContentDispositionFileName.parse(poisoned))
        }
    }

    @Test
    fun iso88591AndLiteralPlusDecodeWithoutFormUrlSpaceConversion() {
        val header = "attachment; filename*=ISO-8859-1'es'Resoluci%F3n+2026%20a%2Bb.pdf"
        assertEquals("Resolución+2026 a+b.pdf", ContentDispositionFileName.parse(header))

        val lowerCharset = "inline; FILENAME*=iso-8859-1''acta%20n%BA1.pdf"
        assertEquals("acta nº1.pdf", ContentDispositionFileName.parse(lowerCharset))
    }

    @Test
    fun malformedOrBlankExtendedValuesFallBackToLegacyFilename() {
        val random = Random(13033)
        val invalidExtValues = listOf(
            "UTF-8''%FF%FE.pdf",
            "UTF-16''hello.pdf",
            "UTF-8''%20%20",
            "\"UTF-8''plain.pdf\"",
            "UTF-8'es'bad%ZZ.pdf",
            "not-an-ext-value",
        )

        repeat(60) { index ->
            val badExt = invalidExtValues[random.nextInt(invalidExtValues.size)]
            val legacy = "fallback_${index}_${random.nextInt(1000)}.pdf"
            val header = if (random.nextBoolean()) {
                "attachment; filename*=$badExt; filename=\"$legacy\""
            } else {
                "attachment; filename=\"$legacy\"; filename*=$badExt"
            }
            assertEquals(legacy, ContentDispositionFileName.parse(header))
            assertNull(ContentDispositionFileName.parse("attachment; filename*=$badExt"))
        }
    }

    @Test
    fun bareUnicodeFilenameTrimsTrailingSpacesAndRejectsInternalTabs() {
        assertEquals(
            "Resolución nº 12·a.pdf",
            ContentDispositionFileName.parse("attachment; filename=Resolución nº 12·a.pdf   "),
        )
        assertNull(ContentDispositionFileName.parse("attachment; filename=doc\tname.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; other=two words; filename=ok.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment; filename=\"   \t  \""))
        assertNull(ContentDispositionFileName.parse("attachment; filename=\"\""))
    }

    @Test
    fun rejectsDuplicatesSyntaxErrorsAndExceedingMaxHeaderLength() {
        val random = Random(13033)
        assertNull(ContentDispositionFileName.parse(null))
        assertNull(ContentDispositionFileName.parse(""))
        assertNull(ContentDispositionFileName.parse("   \t "))
        assertNull(ContentDispositionFileName.parse("; filename=a.pdf"))
        assertNull(ContentDispositionFileName.parse("attachment;; filename=a.pdf"))

        val duplicateKeys = listOf("filename", "filename*", "size", "creation-date")
        repeat(40) {
            val key = duplicateKeys[random.nextInt(duplicateKeys.size)]
            val upper = key.uppercase()
            val header = "attachment; $key=one.pdf; $upper=two.pdf"
            assertNull(ContentDispositionFileName.parse(header))
        }

        val prefix = "attachment; filename=\""
        val suffix = "\""
        val maxPayloadLen = 16_384 - prefix.length - suffix.length
        val exactMaxName = "a".repeat(maxPayloadLen)
        assertEquals(exactMaxName, ContentDispositionFileName.parse(prefix + exactMaxName + suffix))
        assertNull(ContentDispositionFileName.parse(prefix + exactMaxName + "b" + suffix))
    }

    private fun percentEncodeUtf8(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return buildString(bytes.size * 3) {
            for (byte in bytes) {
                val unsigned = byte.toInt() and 0xFF
                if (unsigned in 'a'.code..'z'.code || unsigned in 'A'.code..'Z'.code ||
                    unsigned in '0'.code..'9'.code || unsigned == '.'.code ||
                    unsigned == '-'.code || unsigned == '_'.code || unsigned == '+'.code
                ) {
                    append(unsigned.toChar())
                } else {
                    append('%')
                    append(HEX[unsigned ushr 4])
                    append(HEX[unsigned and 0x0F])
                }
            }
        }
    }

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}
