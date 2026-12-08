package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Failure
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Format
import dev.junta.firmamobile.afirma.servlet.AutoFirmaFormatResolver.Rejected
import java.nio.charset.Charset
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class AutoFirmaXmlEncodingTest {
    @Test fun facturaeInLatin1CannotFallThroughEvenWithPdfMagic() {
        val invoice = "<?xml version='1.0' encoding='ISO-8859-1'?><Facturae>España %PDF-</Facturae>"
            .toByteArray(Charsets.ISO_8859_1)
        assertRejected(Failure.FACTURAE, invoice)
        assertEquals(AfirmaServletParseResult.Unsupported("facturae_not_implemented"), parse(invoice))
        val xml = "<?xml version='1.0' encoding='ISO-8859-1'?><root>España</root>"
            .toByteArray(Charsets.ISO_8859_1)
        assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve(xml))
        // The existing local XAdES engine explicitly supports UTF-8 only.
        assertEquals(AfirmaServletParseResult.Unsupported("local_xml_encoding_not_implemented"), parse(xml))
        val invocation = acceptedGeneral("sign", generalFields(xml, "AUTO") +
            ("serverurl" to "https://service.example/tri"))
        invocation.use {
            assertEquals(NativeRemoteOptions.wireFormat("XAdES"), it.remoteOptions?.format)
            assertArrayEquals(xml, it.payloadCopy())
        }
    }

    @Test fun malformedOrUnknownEncodingCannotFallThroughToPdfOrCades() {
        val fixtures = listOf(
            "<?xml version='1.0' encoding='UNKNOWN'?><Facturae>%PDF-</Facturae>".toByteArray(),
            "<?xml version='1.0' encoding='UTF-16'?><Facturae/>".toByteArray(),
            "<?xml version='1.0' encoding='ISO-8859-1'?><Facturae/>".toByteArray(Charsets.UTF_16LE),
            "<?xml version='1.0' encoding='UTF-8'?><root>España</root>".toByteArray(Charsets.ISO_8859_1),
            "<?xml version='1.0' encoding='US-ASCII'?><root>España</root>".toByteArray(),
            "<?xml version='1.0' encoding=bogus?><root/>".toByteArray(),
            " <?xml version='1.0' encoding='UTF-8'?><root/>".toByteArray(),
            "<?XML version='1.0' encoding='UTF-8'?><root/>".toByteArray(),
            "<?xml version='1.0' encoding='UTF-8'?><root>".toByteArray(),
            byteArrayOf(-17, -69, -65) + "<?xml version='1.0' encoding='ISO-8859-1'?><root/>".toByteArray(),
            byteArrayOf(-1, -2) + "<root/>".toByteArray(Charsets.UTF_16LE) + byteArrayOf(1),
            "<Facturae/>".toByteArray(Charset.forName("UTF-32BE")),
            "<Facturae/>".toByteArray(Charset.forName("UTF-32LE")),
            byteArrayOf(0, 0, 60, 0, 0, 0, 63, 0),
            byteArrayOf(0x4c, 0x6f, 0xa7.toByte(), 0x94.toByte()),
        )
        for (bytes in fixtures) {
            assertRejected(Failure.UNSAFE_XML, bytes)
            assertEquals(AfirmaServletParseResult.Unsupported("unsafe_auto_xml"), parse(bytes))
        }
    }

    @Test fun seededEncodingsPreserveClassificationAndInputBytes() {
        val random = Random(0x584d4c)
        val encodings = listOf(
            Encoding("UTF-8", Charsets.UTF_8),
            Encoding("UTF-8", Charsets.UTF_8, byteArrayOf(-17, -69, -65)),
            Encoding("ISO-8859-1", Charsets.ISO_8859_1),
            Encoding("US-ASCII", Charsets.US_ASCII),
            Encoding("UTF-16", Charsets.UTF_16BE, byteArrayOf(-2, -1)),
            Encoding("UTF-16", Charsets.UTF_16LE, byteArrayOf(-1, -2)),
            Encoding("UTF-16BE", Charsets.UTF_16BE),
            Encoding("UTF-16LE", Charsets.UTF_16LE),
        )
        repeat(320) { index ->
            val spec = encodings[index % encodings.size]
            val name = if ((index / encodings.size) % 2 == 0) "Facturae" else "root"
            val content = if (spec.charset == Charsets.US_ASCII) "Espana" else "España"
            val declaration = if (index % 5 == 0) "UNKNOWN-${random.nextInt(1000)}" else spec.name
            val xml = "<?xml version='1.0' encoding='$declaration'?><$name>" +
                "$content ${random.nextInt()} %PDF-</$name>"
            val bytes = spec.bom + xml.toByteArray(spec.charset)
            val snapshot = bytes.copyOf()
            when {
                declaration != spec.name -> assertRejected(Failure.UNSAFE_XML, bytes)
                name == "Facturae" -> assertRejected(Failure.FACTURAE, bytes)
                else -> assertEquals(Format.XADES, AutoFirmaFormatResolver.resolve(bytes))
            }
            assertArrayEquals(snapshot, bytes)
        }
    }

    private data class Encoding(val name: String, val charset: Charset, val bom: ByteArray = ByteArray(0))

    private fun parse(bytes: ByteArray): AfirmaServletParseResult =
        AfirmaServletInvocationParser.parse("afirma://sign?" + generalFields(bytes, "AUTO").entries
            .joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" },
            "https://portal.example/form")

    private fun assertRejected(failure: Failure, bytes: ByteArray) {
        assertEquals(failure, assertThrows(Rejected::class.java) {
            AutoFirmaFormatResolver.resolve(bytes)
        }.failure)
    }
}
