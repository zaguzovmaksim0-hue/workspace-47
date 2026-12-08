package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/** Classification only: never changes payload bytes or grants signing authority. */
internal object AutoFirmaFormatResolver {
    enum class Format(val label: String) { PADES("PAdES"), XADES("XAdES"), CADES("CAdES") }
    enum class Failure { EMPTY, FACTURAE, UNSAFE_XML }
    class Rejected(val failure: Failure) : IllegalArgumentException(failure.name)

    fun resolve(bytes: ByteArray, rejectMalformedXml: Boolean = false): Format {
        if (bytes.isEmpty()) throw Rejected(Failure.EMPTY)
        // Inspect XML first so a PDF marker inside a Facturae cannot bypass rejection.
        if (isXml(bytes, rejectMalformedXml)) return Format.XADES
        return if (PdfPreviewSource.hasPdfHeaderInPrefix(bytes)) Format.PADES else Format.CADES
    }

    private fun isXml(bytes: ByteArray, rejectMalformedXml: Boolean): Boolean {
        val text = AutoFirmaXmlEncoding.decodeCandidate(bytes) ?: return false
        // Explicit guard also protects Android XML providers lacking JAXP security features.
        rejectUnsafeDeclarations(text)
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
            reader.parse(org.xml.sax.InputSource(StringReader(text)))
            handler.hasRoot
        } catch (_: SAXParseException) {
            if (rejectMalformedXml || AutoFirmaXmlEncoding.hasDeclaration(text)) throw Rejected(Failure.UNSAFE_XML)
            false
        }
    }

    private fun rejectUnsafeDeclarations(text: String) {
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) throw Rejected(Failure.UNSAFE_XML)
    }

    private class RootHandler : DefaultHandler() {
        var hasRoot = false
            private set

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val rootName = localName?.takeIf(String::isNotEmpty) ?: qName?.substringAfterLast(':')
            if (!hasRoot && rootName.equals("Facturae", ignoreCase = true)) {
                throw Rejected(Failure.FACTURAE)
            }
            hasRoot = true
        }

        override fun error(e: SAXParseException) { throw e }
        override fun fatalError(e: SAXParseException) { throw e }
    }
}
