package dev.junta.firmamobile.browser.download

import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class DownloadFileNameRfcTest {
    private fun parse(header: String?) = DownloadFileName.fromContentDisposition(header)

    @Test fun extendedFilenameTakesPrecedenceAndPreservesPlus() {
        assertEquals("Justificante_presentación+1.pdf",
            parse("attachment; filename=legacy.pdf; filename*=UTF-8''Justificante_presentaci%C3%B3n+1.pdf"))
        assertEquals("áéíóúñüç+.pdf", parse("INLINE; FILENAME*=iso-8859-1'es'%E1%E9%ED%F3%FA%F1%FC%E7+.pdf"))
        assertEquals("a+b.pdf", parse("attachment; filename*=UTF-8''a%2Bb.pdf; filename=legacy.pdf"))
        assertEquals("Resolución.pdf", parse("attachment; filename*=UTF-8''Resolucio%CC%81n.pdf"))
    }

    @Test fun legacyQuotedParametersRespectSemicolonsEscapesAndLiteralPercent() {
        assertEquals("a;b+%20.pdf", parse("attachment; x=\"a;b\"; filename=\"a;b+%20.pdf\""))
        assertEquals("a_b.pdf", parse("attachment; filename=\"a\\\"b.pdf\""))
        assertEquals("plain.pdf", parse("attachment ; FILENAME = plain.pdf"))
        assertEquals("ñ.pdf", parse("attachment; filename=\"ñ.pdf\""))
    }

    @Test fun malformedExtendedValuesFallBackButAmbiguousOrInjectedHeadersAreRejected() {
        for (bad in listOf("UTF-8''%ZZ", "UTF-8''%C3", "UTF-8''%C0%AF", "UTF-8''%ED%A0%80",
            "UTF-16''foo", "\"UTF-8''foo.pdf\"", "UTF-8''", "UTF-8''a%2")) {
            assertEquals(bad, "legacy.pdf", parse("attachment; filename=legacy.pdf; filename*=$bad"))
            assertNull(bad, parse("attachment; filename*=$bad"))
        }
        for (bad in listOf(null, "attachment", "attachment; filename=a; FILENAME=b",
            "attachment; filename*=UTF-8''a; filename*=UTF-8''b",
            "attachment; filename=\"unterminated", "attachment; filename=a\r\nX: injected",
            "attachment; filename=a\u0000", "attachment; filename=a, inline; filename=b")) {
            assertNull(bad, parse(bad))
        }
    }

    @Test fun decodedTraversalControlAndReservedNamesAreSanitized() {
        assertEquals("_.._a_b.pdf", parse("attachment; filename*=UTF-8''..%2F..%2Fa%00%0A%5Cb.pdf"))
        assertEquals("_CON.pdf", parse("attachment; filename*=UTF-8''CON.pdf"))
        assertEquals("documento.bin", parse("attachment; filename*=UTF-8''%00.."))
        val long = "ñ".repeat(1500) + ".pdf"
        val parsed = checkNotNull(parse("attachment; filename*=UTF-8''${encode(long, Charsets.UTF_8)}"))
        assertTrue(parsed.endsWith(".pdf"))
        assertTrue(parsed.toByteArray().size <= 180)
    }

    @Test fun seeded500CasesPreserveAccentsAndPlusAndEnforceSafeNames() {
        val rng = Random(81876266L)
        val alphabet = "áéíóúñüçABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+"
        repeat(500) { case ->
            val charset = if (rng.nextBoolean()) Charsets.UTF_8 else Charsets.ISO_8859_1
            val name = List(1 + rng.nextInt(80)) { alphabet[rng.nextInt(alphabet.length)] }.joinToString("") + "+.pdf"
            val unsafe = when (case % 4) {
                0 -> name
                1 -> "../..\\\u0000\n$name"
                2 -> "á".repeat(300) + name
                else -> "$name\u0000\r"
            }
            val extended = "${charset.name()}'es'${encode(unsafe, charset)}"
            val header = if (rng.nextBoolean()) "attachment; filename=legacy.pdf; filename*=$extended"
                else "attachment; filename*=$extended; filename=legacy.pdf"
            val actual = checkNotNull(parse(header))
            assertEquals("case $case", DownloadFileName.safe(unsafe), actual)
            if (case % 4 == 0) assertEquals(name, actual)
            assertTrue(actual.endsWith(".pdf"))
            assertTrue(actual.toByteArray(Charsets.UTF_8).size <= 180)
            assertFalse(actual.any { it.isISOControl() || it in "/\\:*?\"<>|" })
            assertFalse(actual.startsWith('.'))
            assertTrue(Normalizer.isNormalized(actual, Normalizer.Form.NFC))
            assertEquals(actual, actual.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))
        }
    }

    private fun encode(value: String, charset: Charset): String =
        value.toByteArray(charset).joinToString("") { byte ->
            if (byte.toInt() == '+'.code) "+" else "%%%02X".format(byte.toInt() and 0xff)
        }
}
