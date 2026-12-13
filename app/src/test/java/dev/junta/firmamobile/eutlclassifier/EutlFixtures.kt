package dev.junta.firmamobile.eutlclassifier

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

internal val start = Instant.parse("2023-01-01T00:00:00Z")
internal val event = Instant.parse("2024-01-01T00:00:00Z")
internal val end = Instant.parse("2025-01-01T00:00:00Z")
internal const val caService = "http://uri.etsi.org/TrstSvc/Svctype/CA/QC"
internal const val tsaService = "http://uri.etsi.org/TrstSvc/Svctype/TSA/QTST"
internal const val granted = "http://uri.etsi.org/TrstSvc/TrustedList/Svcstatus/granted"
internal const val withdrawn = "http://uri.etsi.org/TrstSvc/TrustedList/Svcstatus/withdrawn"
internal const val info = "http://uri.etsi.org/TrstSvc/TrustedList/SvcInfoExt/"

internal object EutlFixtures {
    private val serial = AtomicLong()
    private val caName = X500Name("CN=Offline test authority")
    private val authority = generate()
    val issuer = ca(authority)
    val namesake = ca(generate())

    private fun generate(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun ca(keys: KeyPair): X509Certificate = build(caName, keys)
        .addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
        .addExtension(
            Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(keys.public),
        )
        .certificate(keys)

    fun leaf(
        vararg entries: ASN1Encodable,
        keyUsage: Int = KeyUsage.digitalSignature,
        eku: List<KeyPurposeId>? = null,
        criticalEku: Boolean = true,
        criticalQc: Boolean = false,
        policy: String? = null,
    ): X509Certificate {
        val builder = build(X500Name("CN=Offline test subject"), generate())
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(keyUsage))
        if (entries.isNotEmpty()) builder.addExtension(Extension.qCStatements, criticalQc, DERSequence(entries))
        if (policy != null) {
            val policies = CertificatePolicies(PolicyInformation(ASN1ObjectIdentifier(policy)))
            builder.addExtension(Extension.certificatePolicies, false, policies)
        }
        if (eku != null) {
            builder.addExtension(Extension.extendedKeyUsage, criticalEku, ExtendedKeyUsage(eku.toTypedArray()))
        }
        return builder.certificate(authority)
    }

    private fun build(name: X500Name, key: KeyPair) = JcaX509v3CertificateBuilder(
        caName,
        BigInteger.valueOf(serial.incrementAndGet()),
        Date.from(start),
        Date.from(end),
        name,
        key.public,
    )

    private fun X509v3CertificateBuilder.certificate(signer: KeyPair): X509Certificate {
        val signed = build(JcaContentSignerBuilder("SHA256withECDSA").build(signer.private))
        return JcaX509CertificateConverter().getCertificate(signed)
    }
}

internal fun source(
    leaf: X509Certificate,
    identity: X509Certificate = EutlFixtures.issuer,
    type: String = caService,
    history: List<ServicePeriod> = listOf(period()),
): VerifiedServiceSource = VerifiedServiceSource { listOf(ServiceHistory(leaf, identity, type, history)) }

internal fun period(
    from: Instant = start,
    until: Instant = end.plusSeconds(1),
    status: String = granted,
    qualifiers: Set<String>? = emptySet(),
) = ServicePeriod(from, until, status, qualifiers)
