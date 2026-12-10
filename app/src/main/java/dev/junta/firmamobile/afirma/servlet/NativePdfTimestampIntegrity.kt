package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.ecAlgorithm
import java.security.MessageDigest
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Null
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampToken

/** Verify the revision imprint and TSA signature, not timestamp trust or legal validity. */
internal object NativePdfTimestampIntegrity {
    private const val MAX_CONTENTS_BYTES = 65_536
    private const val MAX_CERTIFICATES = 10
    private const val LEGACY_SHA1_OID = "1.3.14.3.2.26"

    /** Explicit digest policy for RFC 3161 message imprints and TSA signer digests. */
    fun isSupportedDigestIdentifier(
        identifier: AlgorithmIdentifier,
        allowLegacySha1: Boolean = false,
    ): Boolean {
        val oid = identifier.algorithm.id
        val supported = oid == NISTObjectIdentifiers.id_sha256.id ||
            oid == NISTObjectIdentifiers.id_sha384.id ||
            oid == NISTObjectIdentifiers.id_sha512.id ||
            (allowLegacySha1 && oid == LEGACY_SHA1_OID)
        val parameters = identifier.parameters
        return supported && (parameters == null || parameters.toASN1Primitive() is ASN1Null)
    }

    fun verify(
        contents: ByteArray,
        revision: ByteArray,
        allowLegacySha1: Boolean = false,
    ): Boolean = runCatching {
        val length = checkNotNull(NativeCmsBounds.paddedRootLength(contents, MAX_CONTENTS_BYTES))
        val encoded = contents.copyOf(length)
        try {
            val cms = CMSSignedData(encoded)
            require(cms.signedContentTypeOID == PKCSObjectIdentifiers.id_ct_TSTInfo.id)
            requireCanonicalInfo(cms)
            val token = TimeStampToken(cms)
            val info = token.timeStampInfo
            require(isSupportedDigestIdentifier(info.hashAlgorithm, allowLegacySha1))
            val provider = BundledBouncyCastle.provider
            val calculator = JcaDigestCalculatorProviderBuilder().setProvider(provider).build().get(info.hashAlgorithm)
            calculator.outputStream.use { it.write(revision) }
            require(MessageDigest.isEqual(calculator.digest, info.messageImprintDigest))
            val certificates = token.certificates.getMatches(null)
            require(certificates.size in 1..MAX_CERTIFICATES)
            val certificate = certificates.filter(token.sid::match).single()
            val signer = cms.signerInfos.signers.single()
            require(isSupportedDigestIdentifier(signer.toASN1Structure().digestAlgorithm, allowLegacySha1))
            val algorithm = checkNotNull(
                NativePdfSignerAlgorithms.fromOids(
                    signer.digestAlgOID,
                    signer.encryptionAlgOID,
                    allowSha1 = allowLegacySha1,
                ),
            )
            val leaf = JcaX509CertificateConverter().setProvider(provider).getCertificate(certificate)
            require(algorithm.acceptsCertificate(leaf))
            require(algorithm.ecAlgorithm() == null ||
                signer.toASN1Structure().digestEncryptionAlgorithm.parameters == null)
            token.validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(certificate))
            true
        } finally {
            encoded.fill(0)
        }
    }.getOrDefault(false)

    private fun requireCanonicalInfo(cms: CMSSignedData) {
        val info = (cms.signedContent?.content as? ByteArray)?.copyOf() ?: error("Missing TSTInfo")
        try {
            require(NativeCmsBounds.accepts(info, MAX_CONTENTS_BYTES))
            val parsed = TSTInfo.getInstance(ASN1Primitive.fromByteArray(info))
            val canonical = parsed.getEncoded(ASN1Encoding.DER)
            try {
                require(MessageDigest.isEqual(info, canonical))
                require(parsed.version.value == java.math.BigInteger.ONE)
            } finally { canonical.fill(0) }
        } finally { info.fill(0) }
    }
}
