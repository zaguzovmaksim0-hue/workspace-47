package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException

class NativeXmlStructuralBudgetPropertyTest {
    @Test
    fun depthBoundaryAllows64AndRejects65() {
        val exact64 = buildNestedXml(64)
        NativeXmlStructuralBudget.validate(exact64)

        val over65 = buildNestedXml(65)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(over65)
        }
    }

    @Test
    fun attributesAndNamespacesShareCombinedLimitOf64() {
        NativeXmlStructuralBudget.validate(buildRootWithAttrsAndNamespaces(attrs = 64, namespaces = 0))
        NativeXmlStructuralBudget.validate(buildRootWithAttrsAndNamespaces(attrs = 0, namespaces = 64))
        NativeXmlStructuralBudget.validate(buildRootWithAttrsAndNamespaces(attrs = 32, namespaces = 32))

        listOf(65 to 0, 0 to 65, 32 to 33, 64 to 1).forEach { (attrs, namespaces) ->
            assertThrows(IllegalArgumentException::class.java) {
                NativeXmlStructuralBudget.validate(buildRootWithAttrsAndNamespaces(attrs, namespaces))
            }
        }
    }

    @Test
    fun nodeBudgetAllowsExact20000AndRejects20001AcrossNodeKinds() {
        // Document (1) + root element (1) + 19_998 children = 20_000.
        val exactElements = ("<r>" + "<a/>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(exactElements)
        val overElements = ("<r>" + "<a/>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8)
        val elementError = assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(overElements)
        }
        assertEquals("XML structure exceeds budget", elementError.message)

        val exactComments = ("<r>" + "<!---->".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(exactComments)
        val overComments = ("<r>" + "<!---->".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(overComments)
        }

        val exactPis = ("<r>" + "<?p x?>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(exactPis)
        val overPis = ("<r>" + "<?p x?>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(overPis)
        }
    }

    @Test
    fun textCoalescingAndCdataAccounting() {
        // Multi-chunk text (50k chars and entity-split text) coalesces to 1 node:
        // doc(1) + root(1) + text(1) + 19_997 <a/> = 20_000 (19_998 fails).
        val chunks = listOf("x".repeat(50_000), "a&amp;b&lt;c&gt;d".repeat(5))
        chunks.forEach { text ->
            val exact = ("<r>" + text + "<a/>".repeat(19_997) + "</r>").toByteArray(Charsets.UTF_8)
            NativeXmlStructuralBudget.validate(exact)
            val over = ("<r>" + text + "<a/>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXmlStructuralBudget.validate(over)
            }
        }

        // Adjacent text + CDATA + text counts as 3 nodes:
        // doc(1) + root(1) + text(1) + cdata(1) + text(1) + 19_995 <a/> = 20_000.
        val exactMixed = ("<r>foo<![CDATA[bar]]>baz" + "<a/>".repeat(19_995) + "</r>")
            .toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(exactMixed)
        val overMixed = ("<r>foo<![CDATA[bar]]>baz" + "<a/>".repeat(19_996) + "</r>")
            .toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(overMixed)
        }

        // Document (1) + root (1) + 19_998 CDATA sections = 20_000; 19_999 fails.
        val exactCdata = ("<r>" + "<![CDATA[x]]>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(exactCdata)
        val overCdata = ("<r>" + "<![CDATA[x]]>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(overCdata)
        }
    }

    @Test
    fun rejectsDtdDeclarationsAndMalformedXml() {
        listOf(
            "<!DOCTYPE r><r/>",
            "<!DOCTYPE r SYSTEM \"http://example.invalid/a.dtd\"><r/>",
            "<!DOCTYPE r [<!ENTITY a \"b\">]><r/>",
        ).forEach { xml ->
            val err = assertThrows(SAXException::class.java) {
                NativeXmlStructuralBudget.validate(xml.toByteArray(Charsets.UTF_8))
            }
            assertEquals("XML declaration forbidden", err.message)
        }
        listOf("", "not-xml", "<r><a></r>", "<r a=\"1\" a=\"2\"/>").forEach { broken ->
            assertThrows(SAXParseException::class.java) {
                NativeXmlStructuralBudget.validate(broken.toByteArray(Charsets.UTF_8))
            }
        }
    }

    @Test
    fun randomWellFormedTreesMatchExactBudgetAndAreIdempotentProperty() {
        val random = Random(SEED)
        repeat(ITERATIONS) {
            val depth = random.nextInt(1, 16)
            val attrs = random.nextInt(0, 12)
            val namespaces = random.nextInt(0, 12)
            val comments = random.nextInt(0, 20)
            val pis = random.nextInt(0, 20)
            val cdatas = random.nextInt(0, 20)
            val innerBody = buildString {
                repeat(comments) { append("<!--c$it-->") }
                repeat(pis) { append("<?pi$it data?>") }
                repeat(cdatas) { append("<![CDATA[v$it]]>") }
                append("leaf-text")
            }
            // Nodes: doc(1) + depth elements + attrs + namespaces + comments + pis + cdatas + 1 text.
            val baseNodes = 1 + depth + attrs + namespaces + comments + pis + cdatas + 1
            val exactFill = 20_000 - baseNodes
            val openRoot = buildRootOpenTag(attrs, namespaces)
            val nestedOpen = "<n>".repeat(depth - 1)
            val nestedClose = "</n>".repeat(depth - 1)
            val withinBytes = (openRoot + nestedOpen + innerBody + nestedClose + "<e/>".repeat(exactFill) + "</r>")
                .toByteArray(Charsets.UTF_8)
            val snapshot = withinBytes.copyOf()
            NativeXmlStructuralBudget.validate(withinBytes)
            NativeXmlStructuralBudget.validate(withinBytes)
            assertArrayEquals(snapshot, withinBytes)

            val overBytes = (openRoot + nestedOpen + innerBody + nestedClose + "<e/>".repeat(exactFill + 1) + "</r>")
                .toByteArray(Charsets.UTF_8)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXmlStructuralBudget.validate(overBytes)
            }
        }
    }

    private fun buildNestedXml(depth: Int): ByteArray =
        ("<n>".repeat(depth) + "</n>".repeat(depth)).toByteArray(Charsets.UTF_8)

    private fun buildRootWithAttrsAndNamespaces(attrs: Int, namespaces: Int): ByteArray =
        (buildRootOpenTag(attrs, namespaces) + "</r>").toByteArray(Charsets.UTF_8)

    private fun buildRootOpenTag(attrs: Int, namespaces: Int): String = buildString {
        append("<r")
        repeat(attrs) { append(" a$it=\"v$it\"") }
        repeat(namespaces) { append(" xmlns:p$it=\"urn:ns:$it\"") }
        append(">")
    }

    private companion object {
        const val SEED = 13031
        const val ITERATIONS = 24
    }
}
