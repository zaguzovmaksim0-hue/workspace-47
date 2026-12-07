package dev.junta.firmamobile.afirma.servlet

import org.junit.Assert.*
import org.junit.Test

class NativeLargeXmlBoundsTest {
    @Test fun largeTextDocumentParsesAndSerializesWithinLimit() {
        val content = "A".repeat(3 * 1024 * 1024)
        val input = "<root>$content</root>".toByteArray()
        val document = NativeSigningXml.parse(input, NativeAfirmaLimits.DOCUMENT_BYTES)
        assertEquals(content.length, document.documentElement.textContent.length)
        val canonical = NativeSigningXml.canonical(document, NativeAfirmaLimits.DOCUMENT_BYTES)
        try { assertArrayEquals(input, canonical) } finally { canonical.fill(0) }
        val serialized = NativeSigningXml.serialize(document, NativeAfirmaLimits.DOCUMENT_BYTES)
        try { assertTrue(serialized.size >= input.size) } finally { serialized.fill(0) }
        assertThrows(Exception::class.java) {
            NativeSigningXml.canonical(document, input.size - 1)
        }
        assertThrows(Exception::class.java) {
            NativeSigningXml.serialize(document, input.size - 1)
        }
        input.fill(0)
    }

    @Test fun largeXmlCannotCreateUnboundedDomNodes() {
        val padding = "A".repeat(3 * 1024 * 1024)
        for (structure in listOf("<e/>".repeat(20_001), "<!--c-->".repeat(20_001))) {
            val input = "<root>$padding$structure</root>".toByteArray()
            try {
                assertThrows(Exception::class.java) {
                    NativeSigningXml.parse(input, NativeAfirmaLimits.DOCUMENT_BYTES)
                }
            } finally { input.fill(0) }
        }
    }
}
