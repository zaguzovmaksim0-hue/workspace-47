package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Failure
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Rejected
import java.nio.charset.Charset
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoFirmaXmlEncodingDirectTest {
    private val utf8Bom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())
    private val utf16LeBom = byteArrayOf(0xff.toByte(), 0xfe.toByte())
    private val utf16BeBom = byteArrayOf(0xfe.toByte(), 0xff.toByte())

    @Test
    fun hasDeclarationMatchesCaseInsensitivelyWithLeadingAsciiWhitespaceOnly() {
        val positive = listOf(
            "<?xml version='1.0'?><root/>",
            "<?XML version=\"1.0\" encoding=\"UTF-8\"?><root/>",
            " \t\r\n<?xMl?><root/>",
            "<?xml?>",
        )
        for (sample in positive) {
            assertTrue(sample, AutoFirmaXmlEncoding.hasDeclaration(sample))
        }
        val negative = listOf(
            "",
            "   \t\r\n",
            "<root/>",
            "<?xml-stylesheet type='text/xsl' href='a.xsl'?><root/>",
            "<?xmlfoo version='1.0'?><root/>",
            "<root><?xml version='1.0'?></root>",
            "\uFEFF<?xml version='1.0'?><root/>",
            "\u00A0<?xml version='1.0'?><root/>",
            "\u2003<?xml version='1.0'?><root/>",
            "\u3000<?xml version='1.0'?><root/>",
            "\u000C<?xml version='1.0'?><root/>",
        )
        for (sample in negative) {
            assertFalse(sample, AutoFirmaXmlEncoding.hasDeclaration(sample))
        }
    }

    @Test
    fun decodeCandidateReturnsNullForNonXmlPayloadsIncludingBomPrefixedText() {
        val nonXml = listOf(
            ByteArray(0),
            "   \t\r\n".toByteArray(Charsets.UTF_8),
            "%PDF-1.7\n".toByteArray(Charsets.US_ASCII),
            "plain text <root/>".toByteArray(Charsets.UTF_8),
            utf8Bom + "plain text".toByteArray(Charsets.UTF_8),
            utf16LeBom + "plain".toByteArray(Charsets.UTF_16LE),
            utf16BeBom + "plain".toByteArray(Charsets.UTF_16BE),
            byteArrayOf(0x30, 0x02, 0x05, 0x00),
        )
        for (bytes in nonXml) {
            val snapshot = bytes.copyOf()
            assertNull(AutoFirmaXmlEncoding.decodeCandidate(bytes))
            assertArrayEquals(snapshot, bytes)
        }
    }

    @Test
    fun decodeCandidateStripsBomAndDecodesSupportedEncodingsAndBomlessUtf16() {
        val xml = "<?xml version='1.0' encoding='UTF-8'?><root>España</root>"
        assertEquals(xml, AutoFirmaXmlEncoding.decodeCandidate(utf8Bom + xml.toByteArray(Charsets.UTF_8)))
        val noDecl = "<root>España</root>"
        assertEquals(noDecl, AutoFirmaXmlEncoding.decodeCandidate(utf8Bom + noDecl.toByteArray(Charsets.UTF_8)))
        val latin1 = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><root>España</root>"
        assertEquals(latin1, AutoFirmaXmlEncoding.decodeCandidate(latin1.toByteArray(Charsets.ISO_8859_1)))
        val ascii = "<?xml version='1.0' encoding='US-ASCII'?><root>Espana</root>"
        assertEquals(ascii, AutoFirmaXmlEncoding.decodeCandidate(ascii.toByteArray(Charsets.US_ASCII)))
        val utf16 = "<?xml version='1.0' encoding='UTF-16'?><root>España</root>"
        assertEquals(utf16, AutoFirmaXmlEncoding.decodeCandidate(utf16BeBom + utf16.toByteArray(Charsets.UTF_16BE)))
        assertEquals(utf16, AutoFirmaXmlEncoding.decodeCandidate(utf16LeBom + utf16.toByteArray(Charsets.UTF_16LE)))
        val bomlessBe = " \n<?xml version='1.0' encoding='UTF-16BE'?><root>España</root>"
        assertEquals(bomlessBe, AutoFirmaXmlEncoding.decodeCandidate(bomlessBe.toByteArray(Charsets.UTF_16BE)))
        val bomlessLe = "\t<?xml version='1.0' encoding='UTF-16LE'?><root>España</root>"
        assertEquals(bomlessLe, AutoFirmaXmlEncoding.decodeCandidate(bomlessLe.toByteArray(Charsets.UTF_16LE)))
    }

    @Test
    fun unsupportedUcs4AndEbcdicSignaturesRejectInBothDecodeAndLocalSigning() {
        val signatures = listOf(
            byteArrayOf(0x00, 0x00, 0xfe.toByte(), 0xff.toByte()),
            byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00, 0x00),
            byteArrayOf(0x00, 0x00, 0xff.toByte(), 0xfe.toByte()),
            byteArrayOf(0xfe.toByte(), 0xff.toByte(), 0x00, 0x00),
            byteArrayOf(0x00, 0x00, 0x00, '<'.code.toByte()),
            byteArrayOf('<'.code.toByte(), 0x00, 0x00, 0x00),
            byteArrayOf(0x00, 0x00, '<'.code.toByte(), 0x00),
            byteArrayOf(0x00, '<'.code.toByte(), 0x00, 0x00),
            byteArrayOf(0x4c, 0x6f, 0xa7.toByte(), 0x94.toByte()),
        )
        for (prefix in signatures) {
            val payload = prefix + "<root/>".toByteArray(Charsets.US_ASCII)
            assertUnsafe { AutoFirmaXmlEncoding.decodeCandidate(payload) }
            assertUnsafe { AutoFirmaXmlEncoding.supportsLocalSigning(payload) }
        }
    }

    @Test
    fun malformedPrologMismatchedDeclarationAndInvalidByteSequencesReject() {
        val invalid = listOf(
            "<?xml version='1.0' encoding='UTF-8'".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding=UTF-8?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding=''?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding='UTF-8\"?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding='Windows-1252'?><root/>".toByteArray(Charsets.ISO_8859_1),
            "<?xml version='1.0' encoding='UTF-16'?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding='UTF-16LE'?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding='UTF-16BE'?><root/>".toByteArray(Charsets.UTF_8),
            utf8Bom + "<?xml version='1.0' encoding='ISO-8859-1'?><root/>".toByteArray(Charsets.ISO_8859_1),
            utf16LeBom + "<?xml version='1.0' encoding='UTF-16BE'?><root/>".toByteArray(Charsets.UTF_16LE),
            utf16BeBom + "<?xml version='1.0' encoding='UTF-8'?><root/>".toByteArray(Charsets.UTF_16BE),
            "<root>".toByteArray(Charsets.UTF_8) + byteArrayOf(0xff.toByte(), 0x80.toByte()) + "</root>".toByteArray(),
            "<?xml version='1.0' encoding='US-ASCII'?><root>ñ</root>".toByteArray(Charsets.ISO_8859_1),
            utf16LeBom + "<root/>".toByteArray(Charsets.UTF_16LE) + byteArrayOf(0x00),
            utf16BeBom + "<root>".toByteArray(Charsets.UTF_16BE) + byteArrayOf(0xd8.toByte(), 0x00) +
                "</root>".toByteArray(Charsets.UTF_16BE),
        )
        for (bytes in invalid) {
            assertUnsafe { AutoFirmaXmlEncoding.decodeCandidate(bytes) }
        }
    }

    @Test
    fun supportsLocalSigningAcceptsOnlyUtf8AndRejectsMalformedProlog() {
        val accepted = listOf(
            "<root>España</root>".toByteArray(Charsets.UTF_8),
            utf8Bom + "<root>España</root>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0'?><root/>".toByteArray(Charsets.UTF_8),
            "<?xml version='1.0' encoding='utf-8'?><root/>".toByteArray(Charsets.UTF_8),
            utf8Bom + "<?xml version=\"1.0\" encoding=\"UTF-8\"?><root/>".toByteArray(Charsets.UTF_8),
        )
        for (bytes in accepted) {
            assertTrue(AutoFirmaXmlEncoding.supportsLocalSigning(bytes))
        }
        val declined = listOf(
            "<?xml version='1.0' encoding='ISO-8859-1'?><root/>".toByteArray(Charsets.ISO_8859_1),
            "<?xml version='1.0' encoding='US-ASCII'?><root/>".toByteArray(Charsets.US_ASCII),
            "<?xml version='1.0' encoding='UNKNOWN'?><root/>".toByteArray(Charsets.UTF_8),
            utf16LeBom + "<root/>".toByteArray(Charsets.UTF_16LE),
            utf16BeBom + "<root/>".toByteArray(Charsets.UTF_16BE),
            "<root/>".toByteArray(Charsets.UTF_16LE),
            "<root/>".toByteArray(Charsets.UTF_16BE),
        )
        for (bytes in declined) {
            assertFalse(AutoFirmaXmlEncoding.supportsLocalSigning(bytes))
        }
        assertUnsafe {
            AutoFirmaXmlEncoding.supportsLocalSigning("<?xml version='1.0' encoding='UTF-8'".toByteArray())
        }
        assertUnsafe {
            AutoFirmaXmlEncoding.supportsLocalSigning("<?xml version='1.0' encoding=bad?><root/>".toByteArray())
        }
    }

    @Test
    fun seededPropertyRoundTripsSupportedEncodingsAndRejectsCorruptions() {
        val rng = Random(13022)
        val specs = listOf(
            EncodingSpec("UTF-8", Charsets.UTF_8, ByteArray(0), true),
            EncodingSpec("utf-8", Charsets.UTF_8, utf8Bom, true),
            EncodingSpec("ISO-8859-1", Charsets.ISO_8859_1, ByteArray(0), false),
            EncodingSpec("US-ASCII", Charsets.US_ASCII, ByteArray(0), false),
            EncodingSpec("UTF-16", Charsets.UTF_16BE, utf16BeBom, false),
            EncodingSpec("UTF-16", Charsets.UTF_16LE, utf16LeBom, false),
            EncodingSpec("UTF-16BE", Charsets.UTF_16BE, ByteArray(0), false),
            EncodingSpec("UTF-16LE", Charsets.UTF_16LE, ByteArray(0), false),
        )
        val leads = listOf("", " ", "\t", "\r\n")
        repeat(240) { i ->
            val spec = specs[i % specs.size]
            val quote = if (rng.nextBoolean()) "'" else "\""
            val lead = leads[rng.nextInt(leads.size)]
            val body = if (spec.charset == Charsets.US_ASCII) "ascii-${rng.nextInt(1000)}" else "ñ-${rng.nextInt()}"
            val omitDecl = spec.name.equals("UTF-8", true) && rng.nextInt(4) == 0
            val xml = if (omitDecl) {
                "$lead<doc>$body</doc>"
            } else {
                "$lead<?xml version=${quote}1.0$quote encoding=$quote${spec.name}$quote?><doc>$body</doc>"
            }
            val bytes = spec.bom + xml.toByteArray(spec.charset)
            val snapshot = bytes.copyOf()
            assertEquals("iter=$i spec=${spec.name}", xml, AutoFirmaXmlEncoding.decodeCandidate(bytes))
            assertEquals(
                "iter=$i spec=${spec.name}",
                spec.localSigning,
                AutoFirmaXmlEncoding.supportsLocalSigning(bytes),
            )
            assertArrayEquals(snapshot, bytes)
            if (spec.charset == Charsets.UTF_8) {
                val corrupted = bytes + byteArrayOf(0xc3.toByte())
                assertUnsafe { AutoFirmaXmlEncoding.decodeCandidate(corrupted) }
            }
        }
    }

    private data class EncodingSpec(
        val name: String,
        val charset: Charset,
        val bom: ByteArray,
        val localSigning: Boolean,
    )

    private fun assertUnsafe(block: () -> Unit) {
        val rejected = assertThrows(Rejected::class.java, block)
        assertEquals(Failure.UNSAFE_XML, rejected.failure)
    }
}
