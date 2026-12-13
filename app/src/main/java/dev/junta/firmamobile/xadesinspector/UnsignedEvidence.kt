package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.SoftwareEcCadesDerGate
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.isValidSignerLeafCertificate
import java.math.BigInteger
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
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TSPValidationException
import org.bouncycastle.tsp.TimeStampToken
import org.bouncycastle.tsp.TimeStampTokenInfo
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
    val certs = unsigned?.optional(XADES, "CertificateValues")
    val revocations = unsigned?.optional(XADES, "RevocationValues")
    val certificates = entries(certs, "EncapsulatedX509Certificate", ::X509CertificateHolder)
    val imprints = stamps.map { stamp ->
        inspected({ it }) { imprint(stamp, signature.only(DS, "SignatureValue"), budget, certificates) }
    }
    val responses = entries(revocations?.optional(XADES, "OCSPValues"), "EncapsulatedOCSPValue", ::readResponse)
    val lists = entries(revocations?.optional(XADES, "CRLValues"), "EncapsulatedCRLValue", ::X509CRLHolder)
    return XadesEvidence(versionTwo, policy, imprints, certificates.size, responses.size + lists.size)
}

/** Parse typed containers. No chain, validity or revocation result is inferred. */
private fun <T : Any> entries(parent: Element?, name: String, read: (ByteArray) -> T): List<T> {
    val values = parent?.elements().orEmpty().filter { it.isTag(XADES, name) }
    ensure(values.size <= MAX_VALUES, XmlCheck.LIMIT_EXCEEDED)
    return values.mapNotNull { entry ->
        inspected({ null }) {
            val bytes = entry.binary(MAX_TOKEN_BYTES)
            SoftwareEcCadesDerGate.requireBoundedTree(bytes)
            read(bytes)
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

/** ETSI TS 101 903 G.2.2.16.1.3: legacy omitted method means XMLDSig's Canonical XML 1.0. */
private fun imprint(
    stamp: Element,
    value: Element,
    budget: CanonicalBudget,
    certificates: List<X509CertificateHolder>,
): XmlCheck {
    val method = stamp.optional(DS, "CanonicalizationMethod")?.algorithm() ?: NativeSigningXml.INCLUSIVE_C14N
    val bytes = stamp.only(XADES, "EncapsulatedTimeStamp").binary(MAX_TOKEN_BYTES)
    val info = authenticatedInfo(bytes, certificates)
    val digest = digestFor(
        when (info.messageImprintAlgOID) {
            NISTObjectIdentifiers.id_sha256 -> SHA_256
            NISTObjectIdentifiers.id_sha384 -> SHA_384
            NISTObjectIdentifiers.id_sha512 -> SHA_512
            else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
        },
    )
    budget.stream(value, method, digest::update)
    return if (MessageDigest.isEqual(info.messageImprintDigest, digest.digest())) XmlCheck.MATCH else XmlCheck.MISMATCH
}

/** Parse the two bounded ASN.1 layers before letting the RFC 3161 verifier decode TSTInfo. */
private fun authenticatedInfo(bytes: ByteArray, certificates: List<X509CertificateHolder>): TimeStampTokenInfo {
    SoftwareEcCadesDerGate.requireBoundedTree(bytes)
    val info = ContentInfo.getInstance(bytes)
    require(info.contentType == CMSObjectIdentifiers.signedData)
    val signed = SignedData.getInstance(info.content)
    require(signed.signerInfos.size() == 1)
    val content = signed.encapContentInfo
    require(content.contentType == PKCSObjectIdentifiers.id_ct_TSTInfo)
    SoftwareEcCadesDerGate.requireBoundedTree(ASN1OctetString.getInstance(content.content).octets)
    val token = TimeStampToken(info)
    val timestamp = token.timeStampInfo
    require(timestamp.toASN1Structure().version.value == BigInteger.ONE)
    val supported = NativePdfTimestampIntegrity.isSupportedDigestIdentifier(timestamp.hashAlgorithm)
    ensure(supported, XmlCheck.UNSUPPORTED_ALGORITHM)
    validateSigner(token, certificates)
    return timestamp
}

/** Local CMS, ESS signer binding, exclusive timestamping EKU and genTime validity; not PKIX trust. */
private fun validateSigner(token: TimeStampToken, certificates: List<X509CertificateHolder>) {
    val embedded = token.certificates.getMatches(null)
    ensure(embedded.size <= MAX_VALUES, XmlCheck.LIMIT_EXCEEDED)
    val holder = (embedded + certificates).distinct().single(token.sid::match)
    val signer = token.toCMSSignedData().signerInfos.signers.single()
    val algorithm = NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID)
        ?: throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
    val provider = BundledBouncyCastle.provider
    val leaf = JcaX509CertificateConverter().setProvider(provider).getCertificate(holder)
    ensure(isValidSignerLeafCertificate(leaf) && algorithm.acceptsCertificate(leaf), XmlCheck.UNSUPPORTED_KEY)
    val verifier = JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(holder)
    try {
        token.validate(verifier)
    } catch (_: TSPValidationException) {
        throw InspectionFailure(XmlCheck.MISMATCH)
    }
}
