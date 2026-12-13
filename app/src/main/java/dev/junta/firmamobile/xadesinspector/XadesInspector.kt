package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Bounded offline XMLDSig inspector. Call on a worker, not the UI thread.
 * W3C XMLDSig 1.1 §§ 3.2, 4.4.3, 6: check each reference and SignedInfo independently.
 * UTF-8 only, SHA-2, RSA or named-curve ECDSA, simple local IDs, no network resolver.
 * The optional original is only used for a matching Firma Mobile urn:sha256: reference.
 */
internal object XadesInspector {
    const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_SIGNATURES = 8
    private const val MAX_REFERENCES = 16
    private const val SIGNATURE_HEADER = 3
    private const val INFO_HEADER = 2

    fun inspect(xml: ByteArray, original: ByteArray? = null): XadesInspection {
        if (xml.size > MAX_BYTES || (original?.size ?: 0) > MAX_BYTES) {
            return XadesInspection(XmlInspectionState.LIMIT_EXCEEDED)
        }
        // Keep the exact preflighted bytes stable through SAX budget and hardened DOM parsing.
        val input = xml.copyOf()
        val detached = original?.copyOf()
        return try {
            inspected({ XadesInspection(XmlInspectionState.MALFORMED) }) {
                val document = NativeSigningXml.parse(input, MAX_BYTES)
                readSignatures(document, detached)
            }
        } finally {
            input.fill(0)
            detached?.fill(0)
        }
    }

    private fun readSignatures(document: Document, original: ByteArray?): XadesInspection {
        val nodes = document.getElementsByTagNameNS(DS, "Signature")
        return when {
            nodes.length == 0 -> XadesInspection(XmlInspectionState.UNSIGNED)
            nodes.length > MAX_SIGNATURES -> XadesInspection(XmlInspectionState.LIMIT_EXCEEDED)
            else -> {
                // DOM NodeLists can be live. Snapshot before temporarily excluding an enveloped signature.
                val signatures = List(nodes.length) { nodes.item(it) as Element }
                val budget = CanonicalBudget()
                val results = signatures.map { signature ->
                    inspected({ XmlSignatureReport(it) }) { inspectOne(signature, budget, original) }
                }
                XadesInspection(XmlInspectionState.INSPECTED, results)
            }
        }
    }

    private fun inspectOne(signature: Element, budget: CanonicalBudget, original: ByteArray?): XmlSignatureReport {
        val info = signature.only(DS, "SignedInfo")
        val value = signature.only(DS, "SignatureValue")
        val key = signature.only(DS, "KeyInfo")
        val layout = signature.elements()
        require(layout.take(SIGNATURE_HEADER) == listOf(info, value, key))
        require(layout.drop(SIGNATURE_HEADER).all { it.isTag(DS, "Object") })
        val refs = references(info)
        val verifier = ReferenceVerifier(signature, budget, original)
        val checks = refs.map(verifier::check)
        val material = inspected({ return XmlSignatureReport(it, checks) }) {
            verifySignedInfo(info, key, value, budget)
        }
        val signatureValue = material.check
        return inspected({ XmlSignatureReport(signatureValue, checks, it) }) {
            val evidence = propertiesOf(signature, refs, material.certificate, budget)
            val props = evidence?.let { checks.single { it.coverage == XmlCoverage.SIGNED_PROPERTIES }.digest }
            XmlSignatureReport(signatureValue, checks, props, evidence)
        }
    }

    private fun references(info: Element): List<Element> {
        val layout = info.elements()
        val header = listOf(info.only(DS, "CanonicalizationMethod"), info.only(DS, "SignatureMethod"))
        require(layout.take(INFO_HEADER) == header)
        val refs = layout.drop(INFO_HEADER)
        ensure(refs.size <= MAX_REFERENCES, XmlCheck.LIMIT_EXCEEDED)
        require(refs.isNotEmpty() && refs.all { it.isTag(DS, "Reference") })
        return refs
    }
}
