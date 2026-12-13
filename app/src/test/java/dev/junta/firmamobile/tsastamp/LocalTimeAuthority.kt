package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date
import java.util.Locale
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.ess.ESSCertID
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificate
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampResponseGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore

/** Fresh private keys, never exported. The times are fixed independently of the test runner's clock. */
internal class LocalTimeAuthority private constructor(ec: Boolean) {
    private val provider = BundledBouncyCastle.provider
    private val calculators = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
    private val signature = if (ec) "SHA256withECDSA" else "SHA256withRSA"
    private val pair = if (ec) {
        KeyPairGenerator.getInstance("EC", provider).apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
    } else {
        KeyPairGenerator.getInstance("RSA", provider).apply { initialize(2048) }.generateKeyPair()
    }
    private val subject = X500Name("CN=Local test clock")
    private val policy = ASN1ObjectIdentifier("1.2.3.4")
    val certificate = issueCertificate()

    fun issueCertificate(
        purposes: List<KeyPurposeId> = listOf(KeyPurposeId.id_kp_timeStamping),
        critical: Boolean = true,
        ca: Boolean = false,
        usage: Int = KeyUsage.digitalSignature,
        end: Instant = Instant.parse("2030-01-01T00:00:00Z"),
        altNames: GeneralNames = GeneralNames(altName),
    ): X509CertificateHolder {
        val start = Date.from(Instant.parse("2025-01-01T00:00:00Z"))
        val builder = JcaX509v3CertificateBuilder(subject, BigInteger.ONE, start, Date.from(end), subject, pair.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
            .addExtension(Extension.keyUsage, true, KeyUsage(usage))
            .addExtension(Extension.subjectAlternativeName, false, altNames)
        if (purposes.isNotEmpty()) {
            builder.addExtension(Extension.extendedKeyUsage, critical, ExtendedKeyUsage(purposes.toTypedArray()))
        }
        return builder.build(signer())
    }

    private fun signer() = JcaContentSignerBuilder(signature).setProvider(provider).build(pair.private)

    private fun signerInfo(
        certificate: X509CertificateHolder,
        essDigest: ByteArray? = null,
        legacy: Boolean = false,
        issuerSerial: IssuerSerial? = null,
    ): org.bouncycastle.cms.SignerInfoGenerator {
        var attributes = AttributeTable(org.bouncycastle.asn1.ASN1EncodableVector())
            .add(CMSAttributes.signingTime, Time(Date.from(instant), Locale.ROOT))
        if (legacy) {
            // RFC 3161 v1 certificate identifier only. The actual signature and imprint still use SHA-256.
            val id = ESSCertID(MessageDigest.getInstance("SHA-1").digest(certificate.encoded))
            attributes = attributes.add(PKCSObjectIdentifiers.id_aa_signingCertificate, SigningCertificate(id))
        }
        if (essDigest != null) {
            val id = SigningCertificateV2(ESSCertIDv2(essDigest, issuerSerial))
            attributes = attributes.add(PKCSObjectIdentifiers.id_aa_signingCertificateV2, id)
        }
        return JcaSignerInfoGeneratorBuilder(calculators)
            .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(attributes))
            .build(signer(), certificate)
    }

    /** Produce a complete standard response, including the timestamping certificate. */
    fun reply(request: TsaImprint.Request): ByteArray {
        val parsed = TimeStampRequest(request.encoded)
        val generator = TimeStampTokenGenerator(
            signerInfo(certificate),
            calculators.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            policy,
            true,
        ).apply {
            addCertificates(CollectionStore(listOf(certificate)))
            setTSA(GeneralName(subject))
            setResolution(TimeStampTokenGenerator.R_MILLISECONDS)
            setLocale(Locale.ROOT)
        }
        return TimeStampResponseGenerator(generator, setOf(parsed.messageImprintAlgOID))
            .generateGrantedResponse(parsed, serial, Date.from(instant)).encoded
    }

    /** Also sign controls the normal TSA generator correctly refuses to issue. */
    fun sign(
        request: TsaImprint.Request,
        cert: X509CertificateHolder = certificate,
        nonce: BigInteger? = TimeStampRequest(request.encoded).nonce,
        policyId: ASN1ObjectIdentifier = policy,
        time: String = "20260408123045.123456789Z",
        name: GeneralName? = null,
        extras: Extensions? = null,
        essDigest: ByteArray? = MessageDigest.getInstance("SHA-256").digest(cert.encoded),
        legacy: Boolean = false,
        includeCert: Boolean = true,
        issuerSerial: IssuerSerial? = null,
        encodeInfo: (TSTInfo) -> ByteArray = { it.encoded },
    ): ByteArray {
        val signed = TSTInfo(
            policyId, TimeStampRequest(request.encoded).messageImprint, ASN1Integer(serial),
            ASN1GeneralizedTime(time), null, null, nonce?.let(::ASN1Integer), name, extras,
        )
        val generator = CMSSignedDataGenerator().apply {
            addSignerInfoGenerator(signerInfo(cert, essDigest, legacy, issuerSerial))
            if (includeCert) addCertificate(cert)
        }
        val content = CMSProcessableByteArray(PKCSObjectIdentifiers.id_ct_TSTInfo, encodeInfo(signed))
        return generator.generate(content, true).encoded
    }

    companion object {
        val instant: Instant = Instant.parse("2026-04-08T12:30:45.123Z")
        val serial: BigInteger = BigInteger.ONE.shiftLeft(159) + BigInteger.ONE
        val altName = GeneralName(GeneralName.dNSName, "tsa.example.invalid")
        val rsa by lazy { LocalTimeAuthority(ec = false) }
        val ec by lazy { LocalTimeAuthority(ec = true) }
    }
}
