package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.io.IOException
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1UTCTime
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter

internal fun readCertificate(bytes: ByteArray): X509Certificate {
    val holder = X509CertificateHolder(bytes)
    val certificate = JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider).getCertificate(holder)
    // A lenient provider may normalize e.g. February 30. Never report the resulting different day.
    val raw = holder.toASN1Structure()
    require(raw.startDate.matches(certificate.notBefore.toInstant()))
    require(raw.endDate.matches(certificate.notAfter.toInstant()))
    return certificate
}

private fun Time.matches(value: Instant): Boolean = when (val raw = toASN1Primitive()) {
    is ASN1UTCTime -> raw.toString() == UTC_TIME.format(value)
    is ASN1GeneralizedTime -> raw.timeString == GENERALIZED_TIME.format(value)
    else -> false
}

internal fun inspectCertificates(visible: List<X509Certificate>, at: Instant): List<EndCertificate> =
    visible.filter { it.basicConstraints < 0 }.map { leaf ->
        val period = leaf.period(at)
        val policy = leaf.policyHint()
        EndCertificate(period, leaf.usage(), checkChain(leaf, visible, at), policy, guide(policy, period, at))
    }

internal fun X509Certificate.period(at: Instant): CertificatePeriod {
    val start = notBefore.toInstant()
    val end = notAfter.toInstant()
    val status = when {
        end < start -> TimeStatus.INVALID_PERIOD
        at < start -> TimeStatus.NOT_YET_VALID
        at > end -> TimeStatus.EXPIRED
        else -> TimeStatus.CURRENT
    }
    return CertificatePeriod(start, end, status)
}

private fun X509Certificate.usage(): CertificateUsage {
    val key = getExtensionValue(Extension.keyUsage.id)
    val flags = key?.let { value -> decode(value) { KeyUsage.getInstance(it) } }
    fun flag(bit: Int): UsageFlag = when {
        key == null -> UsageFlag.ABSENT
        flags == null || flags.bytes.all { it.toInt() == 0 } -> UsageFlag.UNREADABLE
        flags.hasUsages(bit) -> UsageFlag.SET
        else -> UsageFlag.NOT_SET
    }
    return CertificateUsage(flag(KeyUsage.digitalSignature), flag(KeyUsage.nonRepudiation), clientAuth())
}

private fun X509Certificate.clientAuth(): ClientAuth {
    val raw = getExtensionValue(Extension.extendedKeyUsage.id) ?: return ClientAuth.ABSENT
    val usage = decode(raw) { ExtendedKeyUsage.getInstance(it) }
    return when {
        usage == null || usage.size() == 0 -> ClientAuth.UNREADABLE
        usage.hasKeyPurposeId(KeyPurposeId.id_kp_clientAuth) -> ClientAuth.EXPLICIT
        usage.hasKeyPurposeId(KeyPurposeId.anyExtendedKeyUsage) -> ClientAuth.ANY_PURPOSE
        else -> ClientAuth.EXCLUDED
    }
}

/** Policy OIDs are untrusted profile hints, never proof of issuer, holder, card, or authority. */
private fun X509Certificate.policyHint(): PolicyHint {
    val raw = getExtensionValue(Extension.certificatePolicies.id) ?: return PolicyHint.ABSENT
    val policies = decode(raw) { CertificatePolicies.getInstance(it).policyInformation }
    val hints = policies.orEmpty().mapNotNull { POLICY_HINTS[it.policyIdentifier.id] }
    return when {
        policies.isNullOrEmpty() -> PolicyHint.UNREADABLE
        hints.isEmpty() -> PolicyHint.UNRECOGNIZED
        hints.size == 1 -> hints.single()
        else -> PolicyHint.CONFLICTING
    }
}

private inline fun <T> decode(raw: ByteArray, read: (ByteArray) -> T): T? = try {
    read(ASN1OctetString.getInstance(raw).octets)
} catch (_: IllegalArgumentException) {
    null
} catch (_: IOException) {
    null
} catch (_: IndexOutOfBoundsException) {
    null
}

private val UTC_TIME = DateTimeFormatter.ofPattern("uuMMddHHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)
private val GENERALIZED_TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

// FNMT DPC Personas Físicas §11.1 and Representación §§79,145; DGP DPC v3.2 §7.1.2.
// Exact identifiers only: a similarly named issuer or an OID prefix is not evidence.
private val POLICY_HINTS = mapOf(
    "1.3.6.1.4.1.5734.3.10.1" to PolicyHint.FNMT_PERSONAL,
    "1.3.6.1.4.1.5734.3.11.1" to PolicyHint.FNMT_REPRESENTATIVE,
    "1.3.6.1.4.1.5734.3.11.2" to PolicyHint.FNMT_REPRESENTATIVE,
    "1.3.6.1.4.1.5734.3.11.3" to PolicyHint.FNMT_REPRESENTATIVE,
    "2.16.724.1.2.2.2.3" to PolicyHint.DNIE_SIGNATURE,
    "2.16.724.1.2.2.2.4" to PolicyHint.DNIE_AUTHENTICATION,
)
