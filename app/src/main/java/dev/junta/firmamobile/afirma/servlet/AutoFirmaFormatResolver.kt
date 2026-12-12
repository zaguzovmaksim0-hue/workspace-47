package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2

/** Classification only: never changes payload bytes or grants signing authority. */
internal object AutoFirmaFormatResolver {
    enum class Format(val label: String) { PADES("PAdES"), XADES("XAdES"), CADES("CAdES"), FACTURAE("FacturaE") }
    enum class Failure { EMPTY, FACTURAE, UNSAFE_XML }
    class Rejected(val failure: Failure) : IllegalArgumentException(failure.name)

    fun resolve(bytes: ByteArray, rejectMalformedXml: Boolean = false): Format {
        if (bytes.isEmpty()) throw Rejected(Failure.EMPTY)
        // Never turn an unrecognised invoice into a generic XML, PDF or binary signature.
        return try {
            when {
                isXml(bytes, rejectMalformedXml) -> Format.XADES
                PdfPreviewSource.hasPdfHeaderInPrefix(bytes) -> Format.PADES
                else -> Format.CADES
            }
        } catch (failure: Rejected) {
            if (failure.failure != Failure.FACTURAE) throw failure
            resolveInvoice(bytes, failure)
        }
    }

    private fun resolveInvoice(bytes: ByteArray, failure: Rejected): Format = try {
        FacturaeInvoice.inspect(bytes)
        Format.FACTURAE
    } catch (_: IllegalArgumentException) {
        throw failure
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
        reader.errorHandler = StrictErrorHandler
        reader.setEntityResolver { _, _ -> rejectUnsafeXml() }
        // Fail closed on a provider that cannot count comments/CDATA/DTD lexical events.
        try {
            reader.setProperty(LEXICAL_HANDLER, handler)
        } catch (_: Exception) {
            rejectUnsafeXml()
        }
        return try {
            reader.parse(org.xml.sax.InputSource(StringReader(text)))
            handler.hasRoot
        } catch (_: SAXParseException) {
            if (rejectMalformedXml || AutoFirmaXmlEncoding.hasDeclaration(text)) rejectUnsafeXml()
            false
        }
    }

    private fun rejectUnsafeXml(): Nothing = throw Rejected(Failure.UNSAFE_XML)

    private fun rejectUnsafeDeclarations(text: String) {
        if (text.contains("<!DOCTYPE", ignoreCase = true) ||
            text.contains("<!ENTITY", ignoreCase = true)
        ) {
            throw Rejected(Failure.UNSAFE_XML)
        }
    }

    private const val MAX_DEPTH = 64
    private const val MAX_NODES = 20_000
    private const val MAX_ATTRIBUTES = 64
    private const val LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler"

    private class XmlNodeBudget {
        private var nodes = 1

        fun consume(amount: Int = 1) {
            if (amount < 0 || nodes > MAX_NODES - amount) throw Rejected(Failure.UNSAFE_XML)
            nodes += amount
        }
    }

    private object StrictErrorHandler : ErrorHandler {
        override fun warning(e: SAXParseException) = Unit
        override fun error(e: SAXParseException) { throw e }
        override fun fatalError(e: SAXParseException) { throw e }
    }

    private class RootHandler : DefaultHandler2() {
        var hasRoot = false
            private set
        private val budget = XmlNodeBudget()
        private var depth = 0
        private var namespaces = 0
        private var inText = false

        override fun startPrefixMapping(prefix: String?, uri: String?) {
            if (++namespaces > MAX_ATTRIBUTES) throw Rejected(Failure.UNSAFE_XML)
        }

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            inText = false
            val rootName = localName?.takeIf(String::isNotEmpty) ?: qName?.substringAfterLast(':')
            if (!hasRoot && rootName.equals("Facturae", ignoreCase = true)) {
                throw Rejected(Failure.FACTURAE)
            }
            hasRoot = true
            depth++
            val attrCount = attributes?.length ?: 0
            if (depth > MAX_DEPTH || attrCount + namespaces > MAX_ATTRIBUTES) {
                throw Rejected(Failure.UNSAFE_XML)
            }
            budget.consume(1 + attrCount + namespaces)
            namespaces = 0
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            inText = false
            depth--
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if (length > 0 && !inText) {
                budget.consume()
                inText = true
            }
        }

        override fun startCDATA() {
            budget.consume()
            inText = true
        }

        override fun endCDATA() { inText = false }

        override fun comment(ch: CharArray?, start: Int, length: Int) {
            budget.consume()
            inText = false
        }

        override fun processingInstruction(target: String?, data: String?) {
            budget.consume()
            inText = false
        }

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw Rejected(Failure.UNSAFE_XML)
        }
    }
}
