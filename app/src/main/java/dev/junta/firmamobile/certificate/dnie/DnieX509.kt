package dev.junta.firmamobile.certificate.dnie

import java.io.IOException
import java.math.BigInteger
import java.time.Instant
import java.util.Locale
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1UTCTime
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.RSAPublicKey
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.Time

/**
 * A strict subset for reporting claimed dates, never a trust decision. Roles must match both
 * DGP certificate policies v3.2 (2.16.724.1.2.2.2.3/.4) and the exclusive key-usage bit.
 */
internal object DnieX509 {
    private const val AUTH = "2.16.724.1.2.2.2.4"
    private const val SIGN = "2.16.724.1.2.2.2.3"
    private const val VERSION_3 = 3
    private const val AUTH_PADDING = 7
    private const val SIGN_PADDING = 6
    private const val RSA_2048 = 2048
    private const val RSA_3072 = 3072
    private const val RSA_4096 = 4096
    private val sizes = setOf(RSA_2048, RSA_3072, RSA_4096)
    private val algorithms = setOf(
        PKCSObjectIdentifiers.sha256WithRSAEncryption, PKCSObjectIdentifiers.sha512WithRSAEncryption,
    )

    @Suppress("TooGenericExceptionCaught") // Malformed ASN.1 may cause unchecked provider errors containing card text.
    fun dates(bytes: ByteArray, role: DnieFile): DnieCertificateDates = try {
        expectDnie(role != DnieFile.DIRECTORY)
        val certificate = Certificate.getInstance(DnieDer.parse(bytes))
        expectDnie(certificate.versionNumber == VERSION_3)
        verifyAlgorithms(certificate)
        verifyRole(certificate, role == DnieFile.AUTHENTICATION)
        val start = certificate.startDate.checkedInstant()
        val end = certificate.endDate.checkedInstant()
        expectDnie(start < end)
        DnieCertificateDates(start, end)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        throw DnieFailure()
    } catch (_: RuntimeException) {
        throw DnieFailure()
    }

    // A lenient provider can turn a non-existent February date into March. Require an exact
    // same-type UTC round trip before displaying either public date (RFC 5280, section 4.1.2.5).
    private fun Time.checkedInstant(): Instant {
        val parsed = date
        val original = toASN1Primitive()
        val canonical = when (original) {
            is ASN1UTCTime -> ASN1UTCTime(parsed, Locale.ROOT)
            is ASN1GeneralizedTime -> ASN1GeneralizedTime(parsed, Locale.ROOT)
            else -> throw DnieFailure()
        }
        expectDnie(original == canonical)
        return parsed.toInstant()
    }

    private fun Extensions.required(id: ASN1ObjectIdentifier): Extension = getExtension(id) ?: throw DnieFailure()

    private fun verifyRole(certificate: Certificate, authentication: Boolean) {
        val extensions = certificate.tbsCertificate.extensions ?: throw DnieFailure()
        val keyUsage = extensions.required(Extension.keyUsage)
        val policy = extensions.required(Extension.certificatePolicies)
        val usage = KeyUsage.getInstance(DnieDer.parse(keyUsage.extnValue.octets))
        val expected = if (authentication) KeyUsage.digitalSignature else KeyUsage.nonRepudiation
        expectDnie(usage.bytes.contentEquals(byteArrayOf(expected.toByte())))
        expectDnie(usage.padBits == if (authentication) AUTH_PADDING else SIGN_PADDING)
        val policies = CertificatePolicies.getInstance(DnieDer.parse(policy.extnValue.octets))
        val roles = policies.policyInformation.map { it.policyIdentifier.id }.filter { it == AUTH || it == SIGN }
        expectDnie(roles.singleOrNull() == if (authentication) AUTH else SIGN)
        extensions.getExtension(Extension.basicConstraints)?.let {
            expectDnie(!BasicConstraints.getInstance(DnieDer.parse(it.extnValue.octets)).isCA)
        }
    }

    private fun verifyAlgorithms(certificate: Certificate) {
        val signed = certificate.signatureAlgorithm
        expectDnie(certificate.tbsCertificate.signature == signed && signed.algorithm in algorithms)
        expectDnie(signed.parameters == null || signed.parameters == DERNull.INSTANCE)
        expectDnie(certificate.signature.padBits == 0 && certificate.signature.bytes.size * Byte.SIZE_BITS in sizes)
        val info = certificate.subjectPublicKeyInfo
        expectDnie(info.algorithm.algorithm == PKCSObjectIdentifiers.rsaEncryption)
        expectDnie(info.algorithm.parameters == null || info.algorithm.parameters == DERNull.INSTANCE)
        expectDnie(info.publicKeyData.padBits == 0)
        val key = info.publicKeyData.bytes.wiping { encoded ->
            val parsed = RSAPublicKey.getInstance(DnieDer.parse(encoded))
            parsed.encoded.wiping { expectDnie(encoded.contentEquals(it)) }
            parsed
        }
        val n = key.modulus
        val e = key.publicExponent
        expectDnie(n.bitLength() in sizes && n.testBit(0) && e > BigInteger.ONE && e < n && e.testBit(0))
    }
}
