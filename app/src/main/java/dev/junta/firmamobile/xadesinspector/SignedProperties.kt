package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.signing.SoftwareEcCadesDerGate
import java.math.BigInteger
import java.security.cert.X509Certificate
import java.time.OffsetDateTime
import javax.security.auth.x500.X500Principal
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.IssuerSerial
import org.w3c.dom.Element

/** ETSI EN 319 132-1 §§ 4, 5.2.2: bind the signed properties and first Cert to this signature only. */
internal fun propertiesOf(
    signature: Element,
    references: List<Element>,
    certificate: X509Certificate?,
    budget: CanonicalBudget,
): XadesEvidence? {
    val external = signature.getElementsByTagNameNS("*", "QualifyingPropertiesReference")
    ensure(external.length == 0, XmlCheck.UNSUPPORTED_PROFILE)
    val typed = references.filter { it.getAttribute("Type") == SIGNED_PROPERTIES_TYPE }
    val qualifiers = signature.getElementsByTagNameNS("*", "QualifyingProperties")
    val candidates = signature.getElementsByTagNameNS("*", "SignedProperties")
    if (qualifiers.length == 0 && candidates.length == 0 && typed.isEmpty()) return null
    require(qualifiers.length == 1 && candidates.length == 1)
    val qualifying = qualifiers.item(0) as Element
    val obj = qualifying.parentNode as Element
    ensure(qualifying.isTag(XADES, "QualifyingProperties"), XmlCheck.UNSUPPORTED_PROFILE)
    require(obj.parentNode === signature && obj.isTag(DS, "Object"))
    val id = signature.getAttribute("Id")
    require(id.isNotEmpty() && qualifying.getAttribute("Target") == "#$id")
    val props = qualifying.only(XADES, "SignedProperties")
    val propId = props.getAttribute("Id")
    require(propId.isNotEmpty() && typed.single().getAttribute("URI") == "#$propId")
    val signed = props.only(XADES, "SignedSignatureProperties")
    val time = signed.only(XADES, "SigningTime")
    require(time.elements().isEmpty())
    OffsetDateTime.parse(time.textContent.trim())
    val v2 = validateBinding(signed, requireNotNull(certificate))
    val policy = policyOf(signed)
    checkFormats(props, references, signature)
    return evidenceOf(qualifying, signature, budget, v2, policy)
}

private fun policyOf(signed: Element): XadesPolicy {
    val policy = signed.optional(XADES, "SignaturePolicyIdentifier") ?: return XadesPolicy.ABSENT
    val item = policy.elements().single()
    return when {
        item.isTag(XADES, "SignaturePolicyImplied") -> {
            require(item.elements().isEmpty() && item.textContent.isBlank())
            XadesPolicy.IMPLIED
        }
        item.isTag(XADES, "SignaturePolicyId") -> {
            require(item.only(XADES, "SigPolicyId").only(XADES, "Identifier").textContent.isNotBlank())
            item.only(XADES, "SigPolicyHash")
            XadesPolicy.EXPLICIT_NOT_EVALUATED
        }
        else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_PROFILE)
    }
}

private fun checkFormats(props: Element, refs: List<Element>, signature: Element) {
    val keyId = signature.only(DS, "KeyInfo").getAttribute("Id")
    val ids = refs.filterNot {
        it.getAttribute("Type") == SIGNED_PROPERTIES_TYPE || it.getAttribute("URI") == "#$keyId"
    }.mapNotNull { it.getAttribute("Id").takeIf(String::isNotEmpty)?.let { id -> "#$id" } }.toSet()
    val data = props.optional(XADES, "SignedDataObjectProperties")
    val formats = data?.elements().orEmpty().filter { it.isTag(XADES, "DataObjectFormat") }
    require(formats.all { it.getAttribute("ObjectReference") in ids })
}

private fun validateBinding(signed: Element, cert: X509Certificate): Boolean {
    val v2 = signed.optional(XADES, "SigningCertificateV2")
    val legacy = signed.optional(XADES, "SigningCertificate")
    val list = listOfNotNull(v2, legacy).single().elements()
    require(list.isNotEmpty() && list.all { it.isTag(XADES, "Cert") })
    val first = list.first()
    val digest = first.only(XADES, "CertDigest")
    ensure(digest.compareDigest { it.update(cert.encoded) } == XmlCheck.MATCH, XmlCheck.MISMATCH)
    if (legacy != null) {
        val issuer = first.only(XADES, "IssuerSerial")
        val principal = X500Principal(issuer.only(DS, "X509IssuerName").leafText(MAX_ISSUER_BYTES))
        val serial = BigInteger(issuer.only(DS, "X509SerialNumber").leafText(MAX_SERIAL_CHARS).trim())
        ensure(principal == cert.issuerX500Principal && serial == cert.serialNumber, XmlCheck.MISMATCH)
    } else {
        first.optional(XADES, "IssuerSerialV2")?.let { validateIssuer(it, cert) }
    }
    return v2 != null
}

private const val MAX_ISSUER_BYTES = 4096
private const val MAX_SERIAL_CHARS = 128

private fun Element.leafText(maxLength: Int): String {
    require(elements().isEmpty())
    return textContent.also { ensure(it.length <= maxLength, XmlCheck.LIMIT_EXCEEDED) }
}

private fun validateIssuer(issuer: Element, cert: X509Certificate) {
    val encoded = issuer.binary(MAX_ISSUER_BYTES)
    SoftwareEcCadesDerGate.requireBoundedTree(encoded)
    val id = IssuerSerial.getInstance(encoded)
    val directory = id.issuer.names.single()
    require(directory.tagNo == GeneralName.directoryName)
    val name = X500Principal(directory.name.toASN1Primitive().encoded)
    ensure(id.serial.value == cert.serialNumber && name == cert.issuerX500Principal, XmlCheck.MISMATCH)
}
