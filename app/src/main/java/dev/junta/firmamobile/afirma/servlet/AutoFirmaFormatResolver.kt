package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/** Classification only: never changes payload bytes or grants signing authority. */
internal object AutoFirmaFormatResolver {
    enum class Format(val label: String) { PADES("PAdES"), XADES("XAdES"), CADES("CAdES") }
    enum class Failure { EMPTY, FACTURAE, UNSAFE_XML }
    class Rejected(val failure: Failure) : IllegalArgumentException(failure.name)

    fun resolve(bytes: ByteArray): Format {
        if (bytes.isEmpty()) throw Rejected(Failure.EMPTY)
        // Inspect XML first so a PDF marker inside a Facturae cannot bypass rejection.
        if (isXml(bytes)) return Format.XADES
        return if (PdfPreviewSource.hasPdfHeaderInPrefix(bytes)) Format.PADES else Format.CADES
    }

    private fun isXml(bytes: ByteArray): Boolean {
        val text = decodeCandidate(bytes)?.takeIf {
            it.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith('<')
        } ?: return false
        // Explicit guard also protects Android XML providers lacking JAXP security features.
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) throw Rejected(Failure.UNSAFE_XML)
        val handler = RootHandler()
        val reader = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.setEntityResolver { _, _ -> throw Rejected(Failure.UNSAFE_XML) }
        return try {
            reader.parse(org.xml.sax.InputSource(ByteArrayInputStream(bytes)))
            handler.hasRoot
        } catch (_: SAXParseException) {
            false
        }
    }

    private fun decodeCandidate(bytes: ByteArray): String? {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    private class RootHandler : DefaultHandler() {
        var hasRoot = false
            private set

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            if (!hasRoot && (localName ?: qName).equals("Facturae", ignoreCase = true)) {
                throw Rejected(Failure.FACTURAE)
            }
            hasRoot = true
        }

        override fun error(e: SAXParseException) { throw e }
        override fun fatalError(e: SAXParseException) { throw e }
    }
}
