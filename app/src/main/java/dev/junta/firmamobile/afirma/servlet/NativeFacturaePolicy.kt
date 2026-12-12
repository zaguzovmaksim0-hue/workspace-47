package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice
import java.util.Locale
import org.w3c.dom.Document
import org.w3c.dom.Element

/** The role is a claim in this signature, not a certificate or representation check. */
internal enum class FacturaeRole(val wire: String) {
    ISSUER("emisor"), SUPPLIER("supplier"),
    RECIPIENT("receptor"), CUSTOMER("customer"),
    THIRD("tercero"), THIRD_PARTY("third party"),
}

/** Kept out of public consent facts, persistent summaries and generated toString methods. */
internal class FacturaeReviewData(
    val invoice: FacturaeInvoice,
    val role: FacturaeRole,
    val sendOnConfirm: Boolean = true,
)

/**
 * https://www.facturae.gob.es/formato/politicas-firma-electronica (3.1, §1.3, SHA-256).
 * AutoFirma bd9254be: AOFacturaESigner, XAdESSigner. The policy identifier is never fetched.
 */
internal object NativeFacturaePolicy {
    const val OUTPUT_LIMIT = dev.junta.firmamobile.signing.XsigVerifier.MAX_XSIG_BYTES
    private const val XA = NativeSigningXml.XADES
    private const val DS = NativeSigningXml.DS
    private const val ROLE = "signerClaimedRoles"
    private const val MIME = "text/xml"
    private const val IDENTIFIER =
        "http://www.facturae.es/politica_de_firma_formato_facturae/politica_de_firma_formato_facturae_v3_1.pdf"
    private const val SHA256 = "http://www.w3.org/2001/04/xmlenc#sha256"
    private const val HASH = "a/vDoueJq9zxWGCFwdsXdlXtkFSEek4XVtmlQCEDaE8="
    private val explicitPolicy = setOf("policyIdentifier", "policyIdentifierHash", "policyIdentifierHashAlgorithm")
    private val allowed = setOf(ROLE, "format", "mimeType") + explicitPolicy

    fun isInvoiceRequest(name: String) = acceptsFormat(name) || name.equals("FacturaEtri", true)

    fun acceptsFormat(name: String): Boolean = name.equals("FacturaE", true) || name.equals("Factura-e", true)

    fun options(properties: Map<String, String>): NativeXadesOptions? {
        val claim = (properties[ROLE] ?: "emisor").lowercase(Locale.ROOT)
        val role = FacturaeRole.entries.singleOrNull { it.wire == claim } ?: return null
        val valid = properties.keys.all { it in allowed } && matchesPolicy(properties) &&
            properties["format"] in setOf(null, "XAdES Enveloped") && properties["mimeType"] in setOf(null, MIME)
        return if (valid) NativeXadesOptions(NativeXadesPackaging.ENVELOPED, MIME, null, facturaeRole = role) else null
    }

    private fun matchesPolicy(values: Map<String, String>): Boolean =
        values.keys.none { it in explicitPolicy } ||
            (values["policyIdentifier"] == IDENTIFIER && values["policyIdentifierHash"] == HASH &&
                values["policyIdentifierHashAlgorithm"] in setOf(SHA256, "SHA-256"))

    fun validate(document: Document, algorithm: SigningAlgorithm, options: NativeXadesOptions) {
        if (options.facturaeRole != null) {
            require(options.packaging == NativeXadesPackaging.ENVELOPED && options.policy == null)
            require(options.contentDescription == null && options.mimeType == MIME)
            require(algorithm != SigningAlgorithm.SHA1_WITH_RSA)
            FacturaeInvoice.inspectDocument(document)
        } else {
            require(!document.documentElement?.localName.equals("Facturae", true))
        }
    }

    fun append(signed: Element, options: NativeXadesOptions) {
        val doc = signed.ownerDocument
        val role = options.facturaeRole
        if (role == null) {
            signed.appendChild(NativeXadesPolicyXml.build(doc, options.policy))
        } else {
            signed.appendChild(policy(doc))
            signed.appendChild(signerRole(doc, role))
        }
    }

    fun verify(signed: Element, options: NativeXadesOptions) {
        val doc = signed.ownerDocument
        val role = options.facturaeRole
        if (role == null) {
            NativeXadesPolicyXml.verify(signed, options.policy)
        } else {
            val actual = NativeSigningXml.one(signed, XA, "SignaturePolicyIdentifier")
            val signer = NativeSigningXml.one(signed, XA, "SignerRole")
            require(actual.isEqualNode(policy(doc)) && signer.isEqualNode(signerRole(doc, role)))
            require(NativeSigningXml.children(signed) == listOf(
                NativeSigningXml.one(signed, XA, "SigningTime"), NativeSigningXml.one(signed, XA, "SigningCertificate"),
                actual, signer,
            ))
        }
    }

    private fun policy(doc: Document) = doc.xa("SignaturePolicyIdentifier").apply {
        appendChild(doc.xa("SignaturePolicyId").apply {
            appendChild(doc.xa("SigPolicyId").apply { appendChild(doc.xa("Identifier", IDENTIFIER)) })
            appendChild(doc.xa("SigPolicyHash").apply {
                appendChild(doc.createElementNS(DS, "ds:DigestMethod").apply {
                    setAttributeNS(null, "Algorithm", SHA256)
                })
                appendChild(doc.createElementNS(DS, "ds:DigestValue").apply { textContent = HASH })
            })
        })
    }

    private fun signerRole(doc: Document, role: FacturaeRole) = doc.xa("SignerRole").apply {
        appendChild(doc.xa("ClaimedRoles").apply { appendChild(doc.xa("ClaimedRole", role.wire)) })
    }

    private fun Document.xa(name: String, value: String? = null): Element =
        createElementNS(XA, "xades:$name").apply { if (value != null) textContent = value }
}
