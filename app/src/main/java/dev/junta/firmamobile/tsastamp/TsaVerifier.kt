package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.afirma.servlet.NativeCmsBounds
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.tsastamp.TsaCheck.Rejected
import java.math.BigInteger
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.util.Locale
import org.bouncycastle.asn1.ASN1Boolean
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.cmp.PKIStatus
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.asn1.tsp.TimeStampResp
import org.bouncycastle.cms.CMSSignedData

internal sealed interface TsaCheck {
    /**
     * The embedded signer signed this imprint and time. PKIX trust, revocation, qualification and
     * the accuracy of the TSA's clock remain unestablished, even when the request nonce matches.
     */
    class IntegrityOnly(
        val generatedAtUtc: Instant,
        val serialNumber: BigInteger,
        val policyOid: String,
        val signerCertificateSha256: String,
        val requestBound: Boolean,
    ) : TsaCheck

    enum class Rejected : TsaCheck {
        MALFORMED, NOT_GRANTED, UNSUPPORTED, IMPRINT_MISMATCH, NONCE_MISMATCH, POLICY_MISMATCH, SIGNER,
    }
}

/** RFC 3161 §§2.4.1–2.4.2. Never infer a bare token from a malformed response, or vice versa. */
internal class TsaVerifier(
    private val expected: TsaImprint,
    private val nonce: BigInteger? = null,
    private val policyOid: String? = null,
) {
    fun token(bytes: ByteArray): TsaCheck = read(bytes) { verify(ContentInfo.getInstance(it)) }

    fun response(bytes: ByteArray): TsaCheck = read(bytes) { root ->
        require(root.size() in 1..2)
        val response = TimeStampResp.getInstance(root)
        val status = response.status
        when (status.status) {
            PKIStatus.granted.value, PKIStatus.grantedWithMods.value -> {
                require(status.failInfo == null)
                verify(requireNotNull(response.timeStampToken))
            }
            else -> {
                require(response.timeStampToken == null)
                Rejected.NOT_GRANTED
            }
        }
    }

    private fun read(bytes: ByteArray, decode: (ASN1Sequence) -> TsaCheck): TsaCheck {
        if (bytes.size !in 1..MAX_BYTES) return Rejected.MALFORMED
        val snapshot = bytes.copyOf()
        return try {
            require(NativeCmsBounds.accepts(snapshot, MAX_BYTES))
            decode(ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(snapshot)))
        } catch (_: Exception) {
            Rejected.MALFORMED
        } finally {
            snapshot.fill(0)
        }
    }

    private fun verify(content: ContentInfo): TsaCheck {
        require(content.contentType == CMSObjectIdentifiers.signedData)
        val cms = CMSSignedData(content)
        require(cms.signedContentTypeOID == PKCSObjectIdentifiers.id_ct_TSTInfo.id)
        val info = signedInfo(cms)
        val time = parseUtc(info.genTime.timeString)
        val fingerprint = TsaSigner.verifiedFingerprint(cms, info.tsa, time) ?: return Rejected.SIGNER
        return mismatch(info)
            ?: TsaCheck.IntegrityOnly(time, info.serialNumber.value, info.policy.id, fingerprint, nonce != null)
    }

    private fun mismatch(info: TSTInfo): Rejected? {
        val imprint = info.messageImprint
        val algorithm = imprint.hashAlgorithm
        return when {
            info.extensions?.hasAnyCriticalExtensions() == true -> Rejected.UNSUPPORTED
            !NativePdfTimestampIntegrity.isSupportedDigestIdentifier(algorithm) -> Rejected.UNSUPPORTED
            !expected.matches(algorithm.algorithm, imprint.hashedMessage) -> Rejected.IMPRINT_MISMATCH
            nonce != null && info.nonce?.value != nonce -> Rejected.NONCE_MISMATCH
            policyOid != null && info.policy.id != policyOid -> Rejected.POLICY_MISMATCH
            else -> null
        }
    }

    private fun signedInfo(cms: CMSSignedData): TSTInfo {
        // The encapsulated OCTET STRING is an independent DER document, not scanned by the outer budget.
        val bytes = cms.signedContent?.content as? ByteArray ?: error("Missing TSTInfo")
        require(NativeCmsBounds.accepts(bytes, MAX_BYTES))
        val info = TSTInfo.getInstance(ASN1Primitive.fromByteArray(bytes))
        val canonical = info.getEncoded(ASN1Encoding.DER)
        require(MessageDigest.isEqual(bytes, canonical) || matchesExplicitFalse(bytes, info))
        require(info.version.value == BigInteger.ONE)
        require(info.accuracy?.seconds?.value?.signum() != -1)
        return info
    }

    private fun matchesExplicitFalse(bytes: ByteArray, info: TSTInfo): Boolean {
        if (info.ordering?.isTrue == true) return false
        // RFC 3161 §2.4.2 also describes an explicit FALSE. Accept only that single deviation
        // from DER, after optional Accuracy. CMS validation always uses the original signed bytes.
        val fields = ASN1Sequence.getInstance(info.toASN1Primitive()).toArray().toMutableList()
        val index = REQUIRED_INFO_FIELDS + if (info.accuracy == null) 0 else 1
        fields.add(index, ASN1Boolean.FALSE)
        return MessageDigest.isEqual(bytes, DERSequence(fields.toTypedArray()).getEncoded(ASN1Encoding.DER))
    }

    companion object {
        private const val REQUIRED_INFO_FIELDS = 5
        private const val MAX_BYTES = 65_536
        private const val NANO_DIGITS = 9
        private val syntax = Regex("[0-9]{14}(?:[.][0-9]{0,8}[1-9])?Z")
        private val utc = DateTimeFormatterBuilder()
            .appendPattern("uuuuMMddHHmmss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, NANO_DIGITS, true)
            .appendLiteral('Z')
            .toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)

        /** Retain up to nine fractional digits. A java.util.Date silently discards sub-millisecond precision. */
        private fun parseUtc(value: String): Instant {
            require(syntax.matches(value))
            return LocalDateTime.parse(value, utc).toInstant(ZoneOffset.UTC)
        }
    }
}
