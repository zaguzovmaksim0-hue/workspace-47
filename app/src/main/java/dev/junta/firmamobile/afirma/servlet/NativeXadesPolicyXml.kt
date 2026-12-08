package dev.junta.firmamobile.afirma.servlet

import java.util.Base64
import org.w3c.dom.Document
import org.w3c.dom.Element

/** Policy metadata is signed, not a claim that the policy document is trusted. */
internal object NativeXadesPolicyXml {
    private const val XA = "http://uri.etsi.org/01903/v1.3.2#"
    private const val DS = "http://www.w3.org/2000/09/xmldsig#"
    private val digestUris = mapOf(
        "SHA-1" to DS + "sha1",
        "SHA-256" to "http://www.w3.org/2001/04/xmlenc#sha256",
        "SHA-384" to "http://www.w3.org/2001/04/xmldsig-more#sha384",
        "SHA-512" to "http://www.w3.org/2001/04/xmlenc#sha512",
    )

    fun build(doc: Document, policy: NativeCadesPolicy?): Element = xa(doc, "SignaturePolicyIdentifier").apply {
        if (policy == null) appendChild(xa(doc, "SignaturePolicyImplied"))
        else appendChild(explicit(doc, policy))
    }

    private fun explicit(doc: Document, policy: NativeCadesPolicy): Element = xa(doc, "SignaturePolicyId").apply {
        appendChild(xa(doc, "SigPolicyId").apply {
            appendChild(xa(doc, "Identifier", "urn:oid:" + policy.identifier).apply {
                setAttributeNS(null, "Qualifier", "OIDAsURN")
            })
        })
        appendChild(xa(doc, "SigPolicyHash").apply {
            appendChild(doc.createElementNS(DS, "ds:DigestMethod").apply {
                setAttributeNS(null, "Algorithm", checkNotNull(digestUris[policy.hashAlgorithm]))
            })
            appendChild(doc.createElementNS(DS, "ds:DigestValue").apply {
                textContent = Base64.getEncoder().encodeToString(policy.hashCopy())
            })
        })
        policy.qualifier?.let { uri ->
            appendChild(xa(doc, "SigPolicyQualifiers").apply {
                appendChild(xa(doc, "SigPolicyQualifier").apply { appendChild(xa(doc, "SPURI", uri)) })
            })
        }
    }

    fun verify(parent: Element, policy: NativeCadesPolicy?) {
        val actual = NativeSigningXml.one(parent, XA, "SignaturePolicyIdentifier")
        val expected = build(parent.ownerDocument, policy)
        require(actual.isEqualNode(expected)) { "XAdES policy differs from requested policy" }
    }

    private fun xa(doc: Document, name: String, text: String? = null): Element =
        doc.createElementNS(XA, "xades:$name").apply { if (text != null) textContent = text }
}
