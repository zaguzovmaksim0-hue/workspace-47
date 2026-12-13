package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.C14N
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.DS
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.XADES
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.children
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.one
import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import org.apache.xml.security.Init
import org.apache.xml.security.signature.XMLSignature
import org.bouncycastle.asn1.x509.Extension
import org.w3c.dom.Element

private const val SHA256 = "http://www.w3.org/2001/04/xmlenc#sha256"
private const val MORE = "http://www.w3.org/2001/04/xmldsig-more#"
private const val PROPERTIES = "http://uri.etsi.org/01903#SignedProperties"
private const val TSL_SIGNING = "0.4.0.2231.3.0"
private const val MIN_RSA_BITS = 2048
private const val MIN_EC_BITS = 256
private const val INFO_SIZE = 4
private val localId = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,127}")

/**
 * Strict SHA-256 subset of ETSI TS 119 612 §5.7 and Annex B. No general URI resolution:
 * pre-authorize exactly the enveloped TL and the operator's signed XAdES properties.
 * Santuario checks the signature and both reference digests with the external pin only.
 */
internal fun verifyTslSignature(root: Element, signer: X509Certificate) {
    require(root.ownerDocument.getElementsByTagNameNS(DS, "Signature").length == 1)
    val signature = one(root, DS, "Signature")
    val parts = listOf("SignedInfo", "SignatureValue", "KeyInfo", "Object")
    require(children(signature) == parts.map { one(signature, DS, it) })
    val info = one(signature, DS, "SignedInfo")
    val items = children(info)
    require(items.size == INFO_SIZE)
    require(items[0].algorithm("CanonicalizationMethod") == C14N)
    require(items[1].algorithm("SignatureMethod") == signer.method())
    val properties = certificateBinding(signature, signer)
    val refs = items.drop(2)
    val data = refs.single { !it.hasAttribute("Type") || it.getAttribute("Type").isEmpty() }
    val metadata = refs.single { it.getAttribute("Type") == PROPERTIES }
    validateReference(data, root, enveloped = true)
    validateReference(metadata, properties, enveloped = false)
    Init.init()
    val verifier = XMLSignature(signature, "", true, BundledBouncyCastle.provider)
    require(verifier.checkSignatureValue(signer.publicKey))
}

private fun X509Certificate.method(): String {
    val usage = requireNotNull(keyUsage)
    require(usage.take(2).any { it } && usage.drop(2).none { it })
    require(extendedKeyUsage?.let { it == listOf(TSL_SIGNING) } != false)
    require(basicConstraints < 0 && !hasUnsupportedCriticalExtension())
    require(getExtensionValue(Extension.basicConstraints.id) != null)
    require(getExtensionValue(Extension.subjectKeyIdentifier.id) != null)
    return when (val key = publicKey) {
        is ECPublicKey -> {
            require(key.params.order.bitLength() >= MIN_EC_BITS)
            MORE + "ecdsa-sha256"
        }
        is RSAPublicKey -> {
            require(key.modulus.bitLength() >= MIN_RSA_BITS)
            MORE + "rsa-sha256"
        }
        else -> error("Unsupported TL signer")
    }
}

private fun certificateBinding(signature: Element, signer: X509Certificate): Element {
    val key = one(signature, DS, "KeyInfo")
    val encoded = one(one(key, DS, "X509Data"), DS, "X509Certificate").binary()
    require(children(key).size == 1 && key.getElementsByTagNameNS(DS, "X509Certificate").length == 1)
    require(MessageDigest.isEqual(signer.encoded, encoded))
    val qualifying = one(one(signature, DS, "Object"), XADES, "QualifyingProperties")
    val signatureId = signature.getAttribute("Id")
    require(localId.matches(signatureId) && qualifying.getAttribute("Target") == "#$signatureId")
    val properties = one(qualifying, XADES, "SignedProperties")
    val signed = one(properties, XADES, "SignedSignatureProperties")
    val certificate = one(one(signed, XADES, "SigningCertificateV2"), XADES, "Cert")
    val digest = one(certificate, XADES, "CertDigest")
    require(one(digest, DS, "DigestMethod").algorithm("DigestMethod") == SHA256)
    val expected = MessageDigest.getInstance("SHA-256").digest(encoded)
    require(MessageDigest.isEqual(expected, one(digest, DS, "DigestValue").binary()))
    return properties
}

private fun validateReference(reference: Element, target: Element, enveloped: Boolean) {
    require(reference.namespaceURI == DS && reference.localName == "Reference" && reference.hasAttribute("URI"))
    val uri = reference.getAttribute("URI")
    if (!enveloped || uri.isNotEmpty()) {
        val id = target.getAttribute("Id")
        require(localId.matches(id) && uri == "#$id")
        target.setIdAttribute("Id", true)
        require(target.ownerDocument.getElementById(id) === target)
    }
    val transforms = if (enveloped) listOf(DS + "enveloped-signature", C14N) else listOf(C14N)
    val chain = one(reference, DS, "Transforms")
    require(children(chain).map { it.algorithm("Transform") } == transforms)
    val method = one(reference, DS, "DigestMethod")
    require(children(reference) == listOf(chain, method, one(reference, DS, "DigestValue")))
    require(method.algorithm("DigestMethod") == SHA256)
}

private fun Element.algorithm(name: String): String {
    require(namespaceURI == DS && localName == name && children(this).isEmpty())
    return getAttribute("Algorithm")
}
