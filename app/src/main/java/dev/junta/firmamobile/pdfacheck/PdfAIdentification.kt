package dev.junta.firmamobile.pdfacheck

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSStream
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.SAXException

private const val MAX_XMP = 256 * 1024
private const val IDENTIFICATION = "http://www.aiim.org/pdfa/ns/id/"
private const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
private const val ADOBE = "adobe:ns:meta/"

/** ISO 19005-1 §6.7 / 19005-2 §6.6. Only catalog metadata describes the document itself. */
internal fun Preflight.identify(root: COSDictionary) {
    val stream = root.dict("Metadata") as? COSStream
    if (stream == null || stream.getNameAsString("Type") != "Metadata" || stream.getNameAsString("Subtype") != "XML") {
        issues += PdfAIssue.XMP_IDENTIFICATION
        return
    }
    val raw = streams.bytes(stream, MAX_XMP)
    try {
        // The application parser gates UTF-8, DTDs, entity declarations, external access and tree size.
        val xml = NativeSigningXml.parse(raw, MAX_XMP, uniqueIds = false)
        readClaim(xml.documentElement)
    } catch (_: SAXException) {
        gaps += PdfAGap.UNREADABLE_XMP
    } catch (_: IllegalArgumentException) {
        gaps += PdfAGap.UNREADABLE_XMP
    } finally {
        raw.fill(0)
    }
}

private fun Preflight.readClaim(root: Element) {
    val fields = claimFields(root)
    val part = fields["part"]?.singleOrNull()
    val level = fields["conformance"]?.singleOrNull()
    when {
        level == "B" && part == "1" -> profile = PdfAProfile.A1B
        level == "B" && part == "2" -> profile = PdfAProfile.A2B
        part in setOf("3", "4") || (part == "2" && level == "U") || (part in setOf("1", "2") && level == "A") ->
            gaps += PdfAGap.OTHER_PROFILE
        else -> issues += PdfAIssue.XMP_IDENTIFICATION
    }
}

private fun Element.matches(namespace: String, local: String) = namespaceURI == namespace && localName == local

private fun claimFields(root: Element): Map<String, List<String>> {
    val rdf = when {
        root.matches(RDF, "RDF") -> root
        root.matches(ADOBE, "xmpmeta") -> NativeSigningXml.children(root).singleOrNull { it.matches(RDF, "RDF") }
        else -> null
    } ?: return emptyMap()
    val fields = mutableMapOf<String, MutableList<String>>()
    for (description in NativeSigningXml.children(rdf)) {
        if (!description.matches(RDF, "Description") || description.getAttributeNS(RDF, "about").isNotEmpty()) {
            continue
        }
        for (name in listOf("part", "conformance")) {
            fields.getOrPut(name) { mutableListOf() }.addAll(description.claimValues(name))
        }
    }
    return fields
}

private fun Element.claimValues(name: String): List<String> = buildList {
    getAttributeNodeNS(IDENTIFICATION, name)?.let { add(identifier(it)) }
    for (child in NativeSigningXml.children(this@claimValues)) {
        if (child.matches(IDENTIFICATION, name)) {
            add(if (NativeSigningXml.children(child).isEmpty()) identifier(child) else "")
        }
    }
}

private fun identifier(node: Node): String = if (node.prefix == "pdfaid") node.textContent.trim() else ""
