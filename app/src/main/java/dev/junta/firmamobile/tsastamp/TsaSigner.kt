package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.acceptsDerSignature
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.signing.isValidSignerLeafCertificate
import java.security.MessageDigest
import java.time.Instant
import org.bouncycastle.asn1.ASN1Null
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStrictStyle
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TimeStampToken
import org.bouncycastle.util.encoders.Hex

/** One signer, one matching embedded leaf. Never add certificates or providers to the system store. */
internal object TsaSigner {
    private const val MAX_CERTIFICATES = 10
    private val provider get() = BundledBouncyCastle.provider

    fun verifiedFingerprint(cms: CMSSignedData, name: GeneralName?, time: Instant): String? = try {
        val signer = cms.signerInfos.signers.single()
        val certificates = cms.certificates.getMatches(null)
        require(certificates.size in 1..MAX_CERTIFICATES)
        val leaf = certificates.single(signer.sid::match)
        require(name == null || matchesName(leaf, name))
        require(time >= leaf.notBefore.toInstant() && time <= leaf.notAfter.toInstant())
        checkAlgorithm(cms, signer, leaf)
        checkBindings(signer, leaf)
        // validate (not isSignatureValid) checks critical and exclusive id-kp-timeStamping EKU,
        // certificate hash and validity at genTime, in addition to CMS attributes and signature.
        TimeStampToken(cms).validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(leaf))
        Hex.toHexString(MessageDigest.getInstance("SHA-256", provider).digest(leaf.encoded))
    } catch (_: Exception) {
        null
    }

    private fun matchesName(leaf: X509CertificateHolder, name: GeneralName): Boolean {
        if (sameName(name, GeneralName(leaf.subject))) return true
        return leaf.getExtension(Extension.subjectAlternativeName)?.let { extension ->
            GeneralNames.getInstance(extension.parsedValue).names.any { sameName(name, it) }
        } ?: false
    }

    // RFC 5280 §7.1: directory strings may differ in encoding, but RDN order is significant.
    private fun sameName(left: GeneralName, right: GeneralName): Boolean = when {
        left.tagNo != right.tagNo -> false
        left.tagNo == GeneralName.directoryName ->
            BCStrictStyle.INSTANCE.areEqual(X500Name.getInstance(left.name), X500Name.getInstance(right.name))
        else -> left == right
    }

    private fun checkAlgorithm(cms: CMSSignedData, signer: SignerInformation, leaf: X509CertificateHolder) {
        val digest = cms.digestAlgorithmIDs.single()
        require(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(digest))
        require(digest.algorithm == signer.digestAlgorithmID.algorithm)
        require(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(signer.digestAlgorithmID))
        val algorithm = requireNotNull(NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID))
        val certificate = JcaX509CertificateConverter().setProvider(provider).getCertificate(leaf)
        require(isValidSignerLeafCertificate(certificate) && algorithm.acceptsCertificate(certificate))
        val parameters = signer.toASN1Structure().digestEncryptionAlgorithm.parameters
        val ec = algorithm.ecAlgorithm()
        if (ec == null) {
            require(parameters == null || parameters.toASN1Primitive() is ASN1Null)
        } else {
            require(parameters == null && ec.acceptsDerSignature(signer.signature))
        }
    }

    /** RFC 5816 permits both ESS IDs. BC 1.86 selects v1 first, so also bind v2 when present. */
    private fun checkBindings(signer: SignerInformation, leaf: X509CertificateHolder) {
        val signed = requireNotNull(signer.signedAttributes)
        val legacy = PKCSObjectIdentifiers.id_aa_signingCertificate
        val modern = PKCSObjectIdentifiers.id_aa_signingCertificateV2
        require(signer.unsignedAttributes?.get(CMSAttributes.counterSignature) == null)
        for (id in listOf(legacy, modern)) {
            require(signed.getAll(id).size() <= 1)
            signed[id]?.let { require(it.attrValues.size() == 1) }
        }
        val value = signed[modern]?.attrValues?.getObjectAt(0) ?: return
        val binding = SigningCertificateV2.getInstance(value).certs.first()
        require(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(binding.hashAlgorithm))
        val hash = TsaHash.entries.single { it.oid == binding.hashAlgorithm.algorithm }
        val expected = MessageDigest.getInstance(hash.jcaName, provider).digest(leaf.encoded)
        require(MessageDigest.isEqual(binding.certHash, expected))
        binding.issuerSerial?.let {
            require(it.serial.value == leaf.serialNumber)
            val issuer = GeneralName(leaf.issuer)
            require(it.issuer.names.any { name -> sameName(name, issuer) })
        }
    }
}
