package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException

class NativeXmlStructuralBudgetTest {
    @Test
    fun nestingDepthAcceptsExactLimitAndRejectsOnePastLimit() {
        val atLimit = nestedXml(64)
        NativeXmlStructuralBudget.validate(atLimit)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(nestedXml(65))
        }
    }

    @Test
    fun attributeAndNamespaceLimitsEnforcedSeparatelyAndCombined() {
        NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(64, 0))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(65, 0))
        }
        NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(0, 64))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(0, 65))
        }
        NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(32, 32))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(33, 32))
        }
        // Namespace counter must reset per element so siblings/children can declare their own.
        val parentNs = (0 until 40).joinToString(" ") { "xmlns:p$it=\"urn:p:$it\"" }
        val childNs = (0 until 40).joinToString(" ") { "xmlns:c$it=\"urn:c:$it\"" }
        NativeXmlStructuralBudget.validate("<r $parentNs><c $childNs/></r>".toByteArray(Charsets.UTF_8))
    }

    @Test
    fun nodeBudgetBoundariesEnforcedForElementsCommentsPisCdataAndAttributes() {
        // 1 document + 1 root + 19_998 children = 20_000 (exact limit).
        NativeXmlStructuralBudget.validate(("<r>" + "<e/>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(("<r>" + "<e/>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8))
        }
        NativeXmlStructuralBudget.validate(("<r>" + "<!--c-->".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(("<r>" + "<!--c-->".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8))
        }
        NativeXmlStructuralBudget.validate(("<r>" + "<?pi d?>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(("<r>" + "<?pi d?>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8))
        }
        NativeXmlStructuralBudget.validate(
            ("<r>" + "<![CDATA[x]]>".repeat(19_998) + "</r>").toByteArray(Charsets.UTF_8),
        )
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(
                ("<r>" + "<![CDATA[x]]>".repeat(19_999) + "</r>").toByteArray(Charsets.UTF_8),
            )
        }
        val fiftyAttrs = (0 until 50).joinToString(" ") { "a$it=\"1\"" }
        // Each <e .../> contributes 1 + 50 = 51 nodes; 2 + 392 * 51 = 19_994 <= 20_000, 393 -> 20_045.
        NativeXmlStructuralBudget.validate(
            ("<r>" + "<e $fiftyAttrs/>".repeat(392) + "</r>").toByteArray(Charsets.UTF_8),
        )
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(
                ("<r>" + "<e $fiftyAttrs/>".repeat(393) + "</r>").toByteArray(Charsets.UTF_8),
            )
        }
    }

    @Test
    fun contiguousLargeTextCountsAsExactlyOneNodeAtBudgetBoundary() {
        val largeText = "X".repeat(100_000)
        // 1 document + 1 root + 19_997 <e/> + 1 coalesced text node = 20_000 (exact limit).
        val atExactLimit = ("<r>" + "<e/>".repeat(19_997) + largeText + "</r>").toByteArray(Charsets.UTF_8)
        NativeXmlStructuralBudget.validate(atExactLimit)
        // Adding one more <e/> pushes total to 20_001, proving the text block contributed 1 node.
        val oneOverLimit = ("<r>" + "<e/>".repeat(19_998) + largeText + "</r>").toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXmlStructuralBudget.validate(oneOverLimit)
        }
    }

    @Test
    fun dtdXxeAndMalformedXmlAreRejected() {
        val dtdPayloads = listOf(
            "<!DOCTYPE r [<!ENTITY a \"b\">]><r>&a;</r>",
            "<!DOCTYPE r SYSTEM \"http://127.0.0.1/evil.dtd\"><r/>",
            "<!DOCTYPE r PUBLIC \"-//X//Y//EN\" \"http://127.0.0.1/p.dtd\"><r/>",
            "<!DOCTYPE r [<!ENTITY % p SYSTEM \"file:///etc/passwd\"> %p;]><r/>",
        )
        for (xml in dtdPayloads) {
            assertThrows(xml, SAXException::class.java) {
                NativeXmlStructuralBudget.validate(xml.toByteArray(Charsets.UTF_8))
            }
        }
        val malformed = listOf(
            "",
            "not xml",
            "<r><unclosed></r>",
            "<r a=\"1\" a=\"2\"/>",
            "<r><a></r></a>",
        )
        for (xml in malformed) {
            assertThrows(xml, SAXParseException::class.java) {
                NativeXmlStructuralBudget.validate(xml.toByteArray(Charsets.UTF_8))
            }
        }
    }

    @Test
    fun seededPropertyValidatesRandomBoundedTreesAndRejectsSingleAxisBreaches() {
        val rng = Random(13022)
        repeat(80) {
            val depth = rng.nextInt(1, 32)
            val width = rng.nextInt(1, 20)
            val attrs = rng.nextInt(0, 16)
            val namespaces = rng.nextInt(0, 16)
            val sb = StringBuilder()
            repeat(depth - 1) { sb.append("<n>") }
            sb.append("<leaf")
            repeat(attrs) { i -> sb.append(" a").append(i).append("=\"").append(rng.nextInt(100)).append('"') }
            repeat(namespaces) { i -> sb.append(" xmlns:ns").append(i).append("=\"urn:t:").append(i).append('"') }
            sb.append('>')
            repeat(width) {
                when (rng.nextInt(4)) {
                    0 -> sb.append("<item/>")
                    1 -> sb.append("<!--").append(rng.nextInt(1000)).append("-->")
                    2 -> sb.append("<?pi ").append(rng.nextInt(1000)).append("?>")
                    else -> sb.append("<![CDATA[v").append(rng.nextInt(1000)).append("]]>")
                }
            }
            sb.append("</leaf>")
            repeat(depth - 1) { sb.append("</n>") }
            val bytes = sb.toString().toByteArray(Charsets.UTF_8)
            val snapshot = bytes.copyOf()
            NativeXmlStructuralBudget.validate(bytes)
            assertArrayEquals(snapshot, bytes)
        }
        // Seeded single-axis breach checks: depth > 64 and attrs + ns > 64.
        repeat(16) {
            val extraDepth = 65 + rng.nextInt(1, 10)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXmlStructuralBudget.validate(nestedXml(extraDepth))
            }
            val split = rng.nextInt(0, 65)
            val attrCount = split
            val nsCount = 65 - split
            assertThrows(IllegalArgumentException::class.java) {
                NativeXmlStructuralBudget.validate(elementWithAttrsAndNamespaces(attrCount, nsCount))
            }
        }
    }

    private fun nestedXml(depth: Int): ByteArray =
        ("<a>".repeat(depth) + "</a>".repeat(depth)).toByteArray(Charsets.UTF_8)

    private fun elementWithAttrsAndNamespaces(attrs: Int, namespaces: Int): ByteArray {
        val attrPart = (0 until attrs).joinToString(" ") { "a$it=\"v\"" }
        val nsPart = (0 until namespaces).joinToString(" ") { "xmlns:n$it=\"urn:$it\"" }
        val joined = listOf(attrPart, nsPart).filter(String::isNotEmpty).joinToString(" ")
        val xml = if (joined.isEmpty()) "<r/>" else "<r $joined/>"
        return xml.toByteArray(Charsets.UTF_8)
    }
}
