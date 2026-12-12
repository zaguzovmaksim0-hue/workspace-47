package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.signing.SoftwareEcCadesDerGate
import java.security.MessageDigest
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.ocsp.BasicOCSPResponse
import org.bouncycastle.asn1.ocsp.OCSPObjectIdentifiers
import org.bouncycastle.asn1.ocsp.OCSPResponse
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.X509CertificateHolder
import org.w3c.dom.Element

private const val MAX_TIMESTAMPS = 8
private const val MAX_TOKEN_BYTES = 128 * 1024
private const val MAX_VALUES = 32

/** Unsigned properties can be added or stripped without breaking XMLDSig. Never promote signer trust. */
internal fun evidenceOf(
    qualifying: Element,
    signature: Element,
    budget: CanonicalBudget,
    versionTwo: Boolean,
    policy: XadesPolicy,
): XadesEvidence {
    val unsigned = qualifying.optional(XADES, "UnsignedProperties")
        ?.optional(XADES, "UnsignedSignatureProperties")
    val stamps = unsigned?.elements().orEmpty().filter { it.isTag(XADES, "SignatureTimeStamp") }
    ensure(stamps.size <= MAX_TIMESTAMPS, XmlCheck.LIMIT_EXCEEDED)
    val imprints = stamps.map { stamp ->
        inspected({ it }) { imprint(stamp, signature.only(DS, "SignatureValue"), budget) }
    }
    val certs = unsigned?.optional(XADES, "CertificateValues")
    val revocations = unsigned?.optional(XADES, "RevocationValues")
    val certificates = entries(certs, "EncapsulatedX509Certificate") { X509CertificateHolder(it) }
    val responses = entries(revocations?.optional(XADES, "OCSPValues"), "EncapsulatedOCSPValue", ::readResponse)
    val lists = entries(revocations?.optional(XADES, "CRLValues"), "EncapsulatedCRLValue") { X509CRLHolder(it) }
    return XadesEvidence(versionTwo, policy, imprints, certificates, responses + lists)
}

/** Parse typed containers. No chain, validity or revocation result is inferred. */
private fun entries(parent: Element?, name: String, read: (ByteArray) -> Unit): Int {
    val values = parent?.elements().orEmpty().filter { it.isTag(XADES, name) }
    ensure(values.size <= MAX_VALUES, XmlCheck.LIMIT_EXCEEDED)
    return values.count { entry ->
        inspected({ false }) {
            val bytes = entry.binary(MAX_TOKEN_BYTES)
            SoftwareEcCadesDerGate.requireBoundedTree(bytes)
            read(bytes)
            true
        }
    }
}

private fun readResponse(bytes: ByteArray) {
    val response = OCSPResponse.getInstance(bytes)
    require(response.responseStatus.intValue == 0)
    val body = requireNotNull(response.responseBytes)
    require(body.responseType == OCSPObjectIdentifiers.id_pkix_ocsp_basic)
    val basic = body.response.octets
    SoftwareEcCadesDerGate.requireBoundedTree(basic)
    BasicOCSPResponse.getInstance(basic)
}

/** Compare the RFC 3161 message imprint with canonical SignatureValue, not the TSA's trust. */
private fun imprint(stamp: Element, value: Element, budget: CanonicalBudget): XmlCheck {
    val method = stamp.optional(DS, "CanonicalizationMethod")?.algorithm()
        ?: throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
    val bytes = stamp.only(XADES, "EncapsulatedTimeStamp").binary(MAX_TOKEN_BYTES)
    SoftwareEcCadesDerGate.requireBoundedTree(bytes)
    val info = ContentInfo.getInstance(bytes)
    require(info.contentType == CMSObjectIdentifiers.signedData)
    val signed = SignedData.getInstance(info.content)
    require(signed.signerInfos.size() == 1)
    val content = signed.encapContentInfo
    require(content.contentType == PKCSObjectIdentifiers.id_ct_TSTInfo)
    val payload = ASN1OctetString.getInstance(content.content).octets
    SoftwareEcCadesDerGate.requireBoundedTree(payload)
    val imprint = TSTInfo.getInstance(payload).messageImprint
    val digest = digestFor(
        when (imprint.hashAlgorithm.algorithm) {
            NISTObjectIdentifiers.id_sha256 -> SHA_256
            NISTObjectIdentifiers.id_sha384 -> SHA_384
            NISTObjectIdentifiers.id_sha512 -> SHA_512
            else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
        },
    )
    budget.stream(value, method, digest::update)
    return if (MessageDigest.isEqual(imprint.hashedMessage, digest.digest())) XmlCheck.MATCH else XmlCheck.MISMATCH
}
