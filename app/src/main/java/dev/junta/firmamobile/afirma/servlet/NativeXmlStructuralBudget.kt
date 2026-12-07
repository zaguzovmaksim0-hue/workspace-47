package dev.junta.firmamobile.afirma.servlet

import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2
import org.xml.sax.helpers.DefaultHandler

/**
 * Reject oversized XML structure before allocating a DOM. The byte limit alone
 * cannot bound the number of short elements, attributes or comments.
 * The caller has already rejected DTD/entity declarations and non-UTF-8 input.
 */
internal object NativeXmlStructuralBudget {
    private const val MAX_NODES = 20_000
    private const val MAX_DEPTH = 64
    private const val MAX_ATTRIBUTES = 64
    private const val LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler"

    fun validate(bytes: ByteArray) {
        val handler = BudgetHandler()
        val reader = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
        }.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.errorHandler = object : DefaultHandler() {
            override fun error(e: SAXParseException) { throw e }
            override fun fatalError(e: SAXParseException) { throw e }
        }
        reader.entityResolver = org.xml.sax.EntityResolver { _, _ ->
            throw SAXException("External XML resource forbidden")
        }
        // Fail closed on a provider that cannot count comments/CDATA.
        reader.setProperty(LEXICAL_HANDLER, handler)
        reader.parse(InputSource(ByteArrayInputStream(bytes)))
    }

    private class BudgetHandler : DefaultHandler2() {
        private var nodes = 1 // Document node.
        private var depth = 0
        private var namespaces = 0
        private var inText = false

        private fun count(amount: Int = 1) {
            require(amount >= 0 && nodes <= MAX_NODES - amount) { "XML structure exceeds budget" }
            nodes += amount
        }

        override fun startPrefixMapping(prefix: String, uri: String) {
            namespaces++
            require(namespaces <= MAX_ATTRIBUTES)
        }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            inText = false
            depth++
            require(depth <= MAX_DEPTH && attributes.length + namespaces <= MAX_ATTRIBUTES)
            count(1 + attributes.length + namespaces)
            namespaces = 0
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            inText = false
            depth--
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (length > 0 && !inText) {
                count()
                inText = true
            }
        }

        override fun startCDATA() {
            count()
            inText = true
        }

        override fun endCDATA() { inText = false }
        override fun comment(ch: CharArray, start: Int, length: Int) { count(); inText = false }
        override fun processingInstruction(target: String, data: String) { count(); inText = false }
        override fun startDTD(name: String, publicId: String?, systemId: String?) {
            throw SAXException("XML declaration forbidden")
        }
    }
}
