package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.tsastamp.TsaCheck.IntegrityOnly
import dev.junta.firmamobile.tsastamp.TsaCheck.Rejected
import java.math.BigInteger
import java.security.MessageDigest
import java.time.Instant
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cmp.PKIFailureInfo
import org.bouncycastle.asn1.cmp.PKIStatus
import org.bouncycastle.asn1.cmp.PKIStatusInfo
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.tsp.TimeStampResp
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TsaVerificationTest {
    private val clock = LocalTimeAuthority.ec
    private val imprint = TsaImprint.of("contenido".toByteArray())
    private val request = imprint.request("1.2.3.4")

    @Test
    fun validSignaturesProveIntegrityButNeverMakeAnEmbeddedCertificateATrustAnchor() {
        for (tsa in listOf(clock, LocalTimeAuthority.rsa)) {
            for (hash in TsaHash.entries) {
                val challenge = TsaImprint.of(byteArrayOf(), hash).request("1.2.3.5")
                val response = tsa.reply(challenge)
                val copy = response.copyOf()
                val result = challenge.verifyResponse(response) as IntegrityOnly
                assertTrue(result.requestBound)
                assertEquals(LocalTimeAuthority.instant, result.generatedAtUtc)
                assertEquals("1.2.3.5", result.policyOid)
                assertEquals(LocalTimeAuthority.serial, result.serialNumber)
                val fingerprint = MessageDigest.getInstance("SHA-256").digest(tsa.certificate.encoded)
                assertEquals(Hex.toHexString(fingerprint), result.signerCertificateSha256)
                assertArrayEquals(copy, response)
            }
        }
    }

    @Test
    fun archiveChecksTheOriginalImprintWithoutClaimingFreshness() {
        val token = clock.sign(request, nonce = null)
        val result = imprint.verifyArchivedToken(token) as IntegrityOnly
        assertEquals(false, result.requestBound)
        assertEquals(Instant.parse("2026-04-08T12:30:45.123456789Z"), result.generatedAtUtc)
        assertEquals(Rejected.NONCE_MISMATCH, request.verifyToken(token))
        assertEquals(Rejected.IMPRINT_MISMATCH, TsaImprint.of(byteArrayOf()).verifyArchivedToken(token))
    }

    @Test
    fun validSignaturesOnDifferentRequestsRemainDistinct() {
        val signed = clock.sign(request)
        val nonce = TimeStampRequest(request.encoded).nonce
        val otherAlgorithm = TsaImprint.of("contenido".toByteArray(), TsaHash.SHA512).request()
        val otherDocument = TsaImprint.of("contenido ".toByteArray()).request()
        assertEquals(Rejected.NONCE_MISMATCH, imprint.request().verifyToken(signed))
        assertEquals(Rejected.NONCE_MISMATCH, request.verifyToken(clock.sign(request, nonce = BigInteger.ONE)))
        assertEquals(Rejected.IMPRINT_MISMATCH, request.verifyToken(clock.sign(otherAlgorithm, nonce = nonce)))
        assertEquals(Rejected.IMPRINT_MISMATCH, request.verifyToken(clock.sign(otherDocument, nonce = nonce)))
        val different = clock.sign(request, policyId = ASN1ObjectIdentifier("1.2.3.6"))
        assertEquals(Rejected.POLICY_MISMATCH, request.verifyToken(different))
        assertTrue(imprint.verifyArchivedToken(different) is IntegrityOnly)
    }

    @Test
    fun responseStatusMustGrantAndCarryOneMatchingToken() {
        val raw = clock.sign(request)
        val token = ContentInfo.getInstance(raw)
        val granted = PKIStatusInfo(PKIStatus.granted)
        val modified = TimeStampResp(PKIStatusInfo(PKIStatus.grantedWithMods), token).encoded
        assertTrue(request.verifyResponse(modified) is IntegrityOnly)
        val rejection = PKIStatusInfo(PKIStatus.rejection)
        assertEquals(Rejected.NOT_GRANTED, request.verifyResponse(TimeStampResp(rejection, null).encoded))
        val failed = PKIStatusInfo(PKIStatus.granted, null, PKIFailureInfo(PKIFailureInfo.systemFailure))
        listOf(
            TimeStampResp(granted, null).encoded,
            TimeStampResp(failed, token).encoded,
            TimeStampResp(rejection, token).encoded,
            modified + byteArrayOf(0),
            raw,
        ).forEach { assertTrue(request.verifyResponse(it) is Rejected) }
        assertTrue(request.verifyToken(modified) is Rejected)
        assertEquals(Rejected.NONCE_MISMATCH, imprint.request().verifyResponse(modified))
    }

    @Test
    fun onlyDedicatedCriticalTimeStampingEkuOnSigningLeaves() {
        val invalid = listOf(
            clock.issueCertificate(critical = false),
            clock.issueCertificate(purposes = emptyList()),
            clock.issueCertificate(purposes = listOf(KeyPurposeId.id_kp_clientAuth)),
            clock.issueCertificate(purposes = listOf(KeyPurposeId.id_kp_timeStamping, KeyPurposeId.id_kp_clientAuth)),
            clock.issueCertificate(usage = KeyUsage.keyEncipherment),
            clock.issueCertificate(ca = true),
        )
        invalid.forEach { assertEquals(Rejected.SIGNER, request.verifyToken(clock.sign(request, cert = it))) }
        assertEquals(Rejected.SIGNER, request.verifyToken(clock.sign(request, includeCert = false)))
        assertEquals(Rejected.SIGNER, request.verifyToken(clock.sign(request, essDigest = ByteArray(32))))
    }

    @Test
    fun signingCertificateBindingsMustAgreeWhenLegacyAndModernIdsCoexist() {
        val legacy = clock.sign(request, legacy = true, essDigest = null)
        assertTrue(request.verifyToken(legacy) is IntegrityOnly)
        assertTrue(request.verifyToken(clock.sign(request, legacy = true)) is IntegrityOnly)
        val conflict = clock.sign(request, legacy = true, essDigest = ByteArray(32))
        assertEquals(Rejected.SIGNER, request.verifyToken(conflict))
        assertEquals(Rejected.SIGNER, request.verifyToken(clock.sign(request, essDigest = null)))
    }

    @Test
    fun genTimeIsStrictUtcAndCertificateValidityIncludesTheLastExactInstant() {
        val leaf = clock.issueCertificate(end = Instant.parse("2026-04-08T12:30:45Z"))
        val end = clock.sign(request, cert = leaf, time = "20260408123045Z")
        assertTrue(request.verifyToken(end) is IntegrityOnly)
        val tooLate = clock.sign(request, cert = leaf, time = "20260408123045.000000001Z")
        assertEquals(Rejected.SIGNER, request.verifyToken(tooLate))
        val notUtc = clock.sign(request, time = "20260408133045+0100")
        assertTrue(request.verifyToken(notUtc) is Rejected)
        val tooPrecise = clock.sign(request, time = "20260408123045.1234567891Z")
        assertEquals(Rejected.MALFORMED, request.verifyToken(tooPrecise))
    }

    @Test
    fun optionalTsaNameIsCheckedAndUnknownCriticalExtensionsFailClosed() {
        val matching = clock.sign(request, name = LocalTimeAuthority.altName)
        val other = GeneralName(GeneralName.dNSName, "elsewhere.example.invalid")
        assertTrue(request.verifyToken(matching) is IntegrityOnly)
        assertEquals(Rejected.SIGNER, request.verifyToken(clock.sign(request, name = other)))
        val oid = ASN1ObjectIdentifier("1.2.3.9")
        val optional = Extensions(Extension(oid, false, byteArrayOf(5, 0)))
        assertTrue(request.verifyToken(clock.sign(request, extras = optional)) is IntegrityOnly)
        val unknown = Extensions(Extension(oid, true, byteArrayOf(5, 0)))
        assertTrue(request.verifyToken(clock.sign(request, extras = unknown)) is Rejected)
    }

    @Test
    fun boundedFramingRejectsTruncatedOversizedOrPaddedTokens() {
        val good = clock.sign(request)
        listOf(
            byteArrayOf(), good.copyOf(1), good.copyOf(good.size - 1), good + byteArrayOf(0),
            good + good, ByteArray(65_537),
        ).forEach { assertTrue(request.verifyToken(it) is Rejected) }
        assertTrue(request.verifyToken(good) is IntegrityOnly)
    }

    @Test
    fun seededMatrixChecksCryptographicSignatureAsWellAsTheImprintAndNonce() {
        val rng = Random(316_158)
        repeat(48) { index ->
            val data = rng.nextBytes(rng.nextInt(1, 2048))
            val hash = TsaHash.entries[index % TsaHash.entries.size]
            val stamp = TsaImprint.of(data, hash)
            val pending = stamp.request()
            val token = clock.sign(pending)
            val original = token.copyOf()
            assertTrue(pending.verifyToken(token) is IntegrityOnly)
            assertEquals(Rejected.NONCE_MISMATCH, stamp.request().verifyToken(token))
            val changed = rng.nextInt(data.size)
            data[changed] = (data[changed].toInt() xor 1).toByte()
            assertEquals(Rejected.IMPRINT_MISMATCH, TsaImprint.of(data, hash).verifyArchivedToken(token))
            assertArrayEquals(original, token)
            val signed = org.bouncycastle.cms.CMSSignedData(token).signerInfos.signers.single().signature
            val start = token.indices.first { i ->
                i + signed.size <= token.size && signed.indices.all { j -> token[i + j] == signed[j] }
            }
            val position = start + rng.nextInt(signed.size / 2, signed.size)
            token[position] = (token[position].toInt() xor 1).toByte()
            assertEquals(Rejected.SIGNER, pending.verifyToken(token))
        }
    }
}
