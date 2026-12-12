package dev.junta.firmamobile.cadesengine

import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.PrivateKeyAccessGate
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.verification.OfflineCadesFixtures
import dev.junta.firmamobile.verification.OfflineCmsFixtures
import dev.junta.firmamobile.verification.OfflineCmsOptions
import dev.junta.firmamobile.verification.OfflineCmsScope
import dev.junta.firmamobile.verification.OfflineCmsSignerInfoFixtures
import dev.junta.firmamobile.verification.OfflineCmsSignerMaterial
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsTrust
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Security
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CadesEngineTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-12T12:34:56Z"), ZoneOffset.UTC)
    private val engine = CadesEngine(clock)
    private val content = "Ejercicio de firma: cañón, €\u0000".toByteArray()
    private val rsa = OfflineCmsFixtures.signer().identity()
    private val ec = OfflineCmsFixtures.signer("SHA384withECDSA", "EC", "secp384r1").identity()
    private val rsaAlgorithm = SigningAlgorithm.SHA256_WITH_RSA
    private val ecAlgorithm = SigningAlgorithm.SHA384_WITH_ECDSA

    @Test
    fun newSignaturesAreDerAndBindTheActualCertificateForEverySupportedPair() {
        val providers = Security.getProviders().map { it.name }
        val p256 = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256r1").identity()
        val p521 = OfflineCmsFixtures.signer("SHA512withECDSA", "EC", "secp521r1").identity()
        val profiles = listOf(
            rsa to rsaAlgorithm,
            rsa to SigningAlgorithm.SHA384_WITH_RSA,
            rsa to SigningAlgorithm.SHA512_WITH_RSA,
            p256 to SigningAlgorithm.SHA256_WITH_ECDSA,
            ec to ecAlgorithm,
            p521 to SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for ((identity, algorithm) in profiles) {
            for (packaging in CadesPackaging.entries) {
                val cms = engine.sign(content, identity, algorithm, packaging).bytes()
                verifyIndependent(cms, content, packaging, 1)
                val report = engine.verify(cms, packaging.original(content))
                assertEquals(OfflineCmsStatus.VERIFIED, report.integrity.status)
                assertEquals(OfflineCmsScope.INTEGRITY_ONLY, report.integrity.scope)
                assertEquals(OfflineCmsTrust.NOT_EVALUATED, report.integrity.trust)
                assertEquals(packaging, report.packaging)
                assertEquals(1, report.signingCertificateV2Count)
            }
        }
        assertEquals(providers, Security.getProviders().map { it.name })
    }

    @Test
    fun absentOriginalIsNotAnEmptyFileAndExtraneousContentCannotOverrideAttachment() {
        val empty = byteArrayOf()
        val detached = engine.sign(empty, rsa, rsaAlgorithm, CadesPackaging.DETACHED).bytes()
        assertEquals(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED, engine.verify(detached).integrity.status)
        assertEquals(OfflineCmsStatus.VERIFIED, engine.verify(detached, empty).integrity.status)
        assertEquals(OfflineCmsStatus.INVALID, engine.verify(detached, byteArrayOf(0)).integrity.status)
        val attached = engine.sign(empty, rsa, rsaAlgorithm, CadesPackaging.ATTACHED).bytes()
        assertEquals(CadesPackaging.ATTACHED, engine.verify(attached).packaging)
        assertEquals(OfflineCmsStatus.INVALID, engine.verify(attached, empty).integrity.status)
    }

    @Test
    fun ordinaryCmsDoesNotAcquireAnInventedCertificateBindingAfterCosign() {
        val signer = OfflineCmsFixtures.signer()
        for (direct in listOf(false, true)) {
            for (packaging in CadesPackaging.entries) {
                val options = OfflineCmsOptions(
                    directSignature = direct,
                    encapsulate = packaging == CadesPackaging.ATTACHED,
                )
                val cms = OfflineCmsFixtures.signed(content, listOf(signer), options)
                val original = packaging.original(content)
                val before = engine.verify(cms, original)
                assertEquals(1, before.integrity.verifiedSigners)
                assertEquals(0, before.signingCertificateV2Count)
                val merged = engine.cosign(cms, ec, ecAlgorithm, original).bytes()
                val after = engine.verify(merged, original)
                assertEquals(2, after.integrity.verifiedSigners)
                assertEquals(1, after.signingCertificateV2Count)
                assertPreserved(cms, merged)
            }
        }
    }

    @Test
    fun differentDigestFamiliesCanApproveTheSameFileWithoutChangingOriginalRecords() {
        val third = OfflineCmsFixtures.signer("SHA512withECDSA", "EC", "secp521r1").identity()
        for (packaging in CadesPackaging.entries) {
            val original = packaging.original(content)
            val first = engine.sign(content, rsa, rsaAlgorithm, packaging).bytes()
            val saved = first.copyOf()
            val second = engine.cosign(first, ec, ecAlgorithm, original).bytes()
            val thirdAlgorithm = SigningAlgorithm.SHA512_WITH_ECDSA
            val merged = engine.cosign(second, third, thirdAlgorithm, original).bytes()
            assertArrayEquals(saved, first)
            assertPreserved(first, second)
            assertPreserved(second, merged)
            verifyIndependent(merged, content, packaging, 3)
            assertEquals(3, CMSSignedData(merged).digestAlgorithmIDs.size)
            assertEquals(3, engine.verify(merged, original).signingCertificateV2Count)
        }
    }

    @Test
    fun noKeyAccessOnMissingWrongOrAmbiguousOriginalAndNoDuplicateApproval() {
        val gate = CountingGate()
        val candidate = ec.gatedBy(gate)
        val first = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.DETACHED).bytes()
        val attached = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.ATTACHED).bytes()
        assertRefused(CadesFailure.ORIGINAL_REQUIRED, engine.cosign(first, candidate, ecAlgorithm))
        assertRefused(CadesFailure.INVALID, engine.cosign(first, candidate, ecAlgorithm, content + 1))
        assertRefused(CadesFailure.INVALID, engine.cosign(attached, candidate, ecAlgorithm, content))
        assertRefused(CadesFailure.ALREADY_SIGNED, engine.cosign(first, rsa.gatedBy(gate), rsaAlgorithm, content))
        assertEquals(0, gate.calls)
    }

    @Test
    fun aDifferentCertificateWithTheSameIdentifierIsNotReportedAsAlreadySigned() {
        val collision = OfflineCmsFixtures.signer(
            "SHA384withECDSA",
            "EC",
            "secp384r1",
            serial = rsa.certificate.serialNumber.longValueExact(),
        ).identity()
        val first = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.ATTACHED).bytes()
        val gate = CountingGate()
        val result = engine.cosign(first, collision.gatedBy(gate), ecAlgorithm)
        assertRefused(CadesFailure.CERTIFICATE_OR_ALGORITHM, result)
        assertEquals(0, gate.calls)
    }

    @Test
    fun aClosedKeyGateIsNotRetriedAndAMismatchedPrivateKeyCannotProduceAnApproval() {
        val gate = CountingGate { error("Cancelled") }
        val denied = engine.sign(content, rsa.gatedBy(gate), rsaAlgorithm, CadesPackaging.ATTACHED)
        assertRefused(CadesFailure.SIGNATURE_FAILED, denied)
        assertEquals(1, gate.calls)
        val unrelated = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val wrong = UnlockedIdentity(unrelated.private, rsa.certificate, listOf(rsa.certificate), rsa.summary)
        val refused = engine.sign(content, wrong, rsaAlgorithm, CadesPackaging.DETACHED)
        assertRefused(CadesFailure.SIGNATURE_FAILED, refused)
    }

    @Test
    fun cosignKeepsTheDocumentAndTheHistoryThatWereVerifiedBeforeTheKeyGate() {
        val original = content.copyOf()
        val encoded = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.DETACHED).bytes()
        val before = encoded.copyOf()
        val gate = CountingGate {
            content.fill(0)
            encoded.fill(0)
        }
        val after = engine.cosign(encoded, ec.gatedBy(gate), ecAlgorithm, content).bytes()
        assertTrue(gate.calls > 0)
        assertPreserved(before, after)
        verifyIndependent(after, original, CadesPackaging.DETACHED, 2)
    }

    @Test
    fun theLargestAllowedDocumentRoundTripsWithAndWithoutEncapsulation() {
        val bytes = ByteArray(OfflineCmsFixtures.MAX_CONTENT_BYTES)
        bytes[bytes.lastIndex] = 1
        for (packaging in CadesPackaging.entries) {
            val encoded = engine.sign(bytes, rsa, rsaAlgorithm, packaging).bytes()
            assertEquals(OfflineCmsStatus.VERIFIED, engine.verify(encoded, packaging.original(bytes)).integrity.status)
        }
    }

    @Test
    fun tamperingWithAnySignerOrBindingBlocksNewKeyUseEvenWhenOthersAreGood() {
        val first = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.ATTACHED).bytes()
        val second = engine.cosign(first, ec, ecAlgorithm).bytes()
        val gate = CountingGate()
        val fixture = OfflineCadesFixtures()
        val wrongReference = fixture.binding(fixture.certId(hash = ByteArray(32)))
        val badInputs = listOf(
            OfflineCmsSignerInfoFixtures.tamperSignature(second, 0),
            OfflineCmsSignerInfoFixtures.tamperSignature(second, 1),
            OfflineCmsSignerInfoFixtures.duplicateFirstSigner(second),
            fixture.signed(wrongReference),
            fixture.signed(fixture.binding(), fixture.binding()),
            second + 0,
            second.copyOf(second.size - 1),
        )
        for (invalid in badInputs) {
            val check = engine.verify(invalid)
            assertEquals(OfflineCmsStatus.INVALID, check.integrity.status)
            assertEquals(0, check.integrity.verifiedSigners)
            assertEquals(0, check.signingCertificateV2Count)
            assertNull(check.packaging)
            assertRefused(CadesFailure.INVALID, engine.cosign(invalid, rsa.gatedBy(gate), rsaAlgorithm))
        }
        assertEquals(0, gate.calls)
    }

    @Test
    fun unsuitableKeysAndExpiredCertificatesAreRejectedBeforeUse() {
        val gate = CountingGate()
        val expired = OfflineCmsFixtures.signer(notAfter = Date.from(clock.instant().minusSeconds(1))).identity()
        val future = OfflineCmsFixtures.signer(notBefore = Date.from(clock.instant().plusSeconds(1))).identity()
        for ((identity, algorithm) in listOf(
            rsa to SigningAlgorithm.SHA1_WITH_RSA,
            rsa to ecAlgorithm,
            expired to rsaAlgorithm,
            future to rsaAlgorithm,
        )) {
            val result = engine.sign(content, identity.gatedBy(gate), algorithm, CadesPackaging.ATTACHED)
            assertRefused(CadesFailure.CERTIFICATE_OR_ALGORITHM, result)
        }
        assertEquals(0, gate.calls)
    }

    @Test
    fun callerArraysAreSnapshottedBeforeAccessAndOutputCloses() {
        val original = content.copyOf()
        val gate = CountingGate { content.fill(0) }
        val output = engine.sign(content, rsa.gatedBy(gate), rsaAlgorithm, CadesPackaging.ATTACHED)
        val owned = (output as CadesWrite.Signed).signature
        val buffered = owned.withBytes { it }
        assertArrayEquals(original, CMSSignedData(buffered).signedContent.content as ByteArray)
        assertTrue(gate.calls > 0)
        owned.close()
        assertTrue(buffered.all { it == 0.toByte() })
        assertThrows(IllegalStateException::class.java) { owned.withBytes { it.size } }
    }

    @Test
    fun limitChecksRejectOversizeInputsWithoutTouchingKeys() {
        val gate = CountingGate()
        val largeFile = ByteArray(OfflineCmsFixtures.MAX_CONTENT_BYTES + 1)
        val largeCms = ByteArray(OfflineCmsFixtures.MAX_CMS_BYTES + 1)
        val candidate = ec.gatedBy(gate)
        val oversized = engine.sign(largeFile, candidate, ecAlgorithm, CadesPackaging.DETACHED)
        assertRefused(CadesFailure.LIMIT_EXCEEDED, oversized)
        assertRefused(CadesFailure.LIMIT_EXCEEDED, engine.cosign(largeCms, candidate, ecAlgorithm))
        assertRefused(CadesFailure.LIMIT_EXCEEDED, engine.cosign(byteArrayOf(), candidate, ecAlgorithm, largeFile))
        assertEquals(OfflineCmsStatus.LIMIT_EXCEEDED, engine.verify(largeCms).integrity.status)
        assertEquals(0, gate.calls)
    }

    @Test
    fun eightIndependentlyGeneratedSignersAllowedNinthRefusedBeforeSigning() {
        val generator = KeyPairGenerator.getInstance("EC", OfflineCmsFixtures.provider)
        generator.initialize(ECGenParameterSpec("secp384r1"))
        var encoded = engine.sign(content, rsa, rsaAlgorithm, CadesPackaging.DETACHED).bytes()
        for (number in 2..8) {
            val pair = generator.generateKeyPair()
            val cert = OfflineCmsFixtures.certificate(pair, 1_000_000L + number)
            val next = OfflineCmsSignerMaterial(pair, cert, "SHA384withECDSA").identity()
            val merged = engine.cosign(encoded, next, ecAlgorithm, content).bytes()
            assertPreserved(encoded, merged)
            encoded = merged
        }
        assertEquals(8, engine.verify(encoded, content).integrity.verifiedSigners)
        val gate = CountingGate()
        assertRefused(CadesFailure.LIMIT_EXCEEDED, engine.cosign(encoded, ec.gatedBy(gate), ecAlgorithm, content))
        assertEquals(0, gate.calls)
    }

    @Test
    fun seededBinaryPayloadsRetainEveryByteAndRejectEveryChangedOriginal() {
        val random = Random(0xCA_DE_51)
        val sizes = listOf(1, 2, 31, 32, 127, 128, 255, 256, 1024, 65_535, 65_536)
        repeat(48) { n ->
            val bytes = random.nextBytes(sizes.getOrElse(n) { random.nextInt(1, 1025) })
            val copy = bytes.copyOf()
            val packaging = CadesPackaging.entries.random(random)
            val first = engine.sign(bytes, rsa, rsaAlgorithm, packaging).bytes()
            val merged = engine.cosign(first, ec, ecAlgorithm, packaging.original(bytes)).bytes()
            assertArrayEquals(copy, bytes)
            assertPreserved(first, merged)
            verifyIndependent(merged, bytes, packaging, 2)
            val bad = random.nextInt(bytes.size)
            val altered = bytes.copyOf().also { it[bad] = (it[bad].toInt() xor 1).toByte() }
            if (packaging == CadesPackaging.DETACHED) {
                assertEquals(OfflineCmsStatus.INVALID, engine.verify(merged, altered).integrity.status)
            } else {
                val data = cmsData(merged)
                val encapsulated = org.bouncycastle.asn1.cms.ContentInfo(
                    data.encapContentInfo.contentType,
                    org.bouncycastle.asn1.DEROctetString(altered),
                )
                val changed = SignedData(data.digestAlgorithms, encapsulated, data.certificates, null, data.signerInfos)
                val invalid = org.bouncycastle.asn1.cms.ContentInfo(PKCSObjectIdentifiers.signedData, changed)
                val check = engine.verify(invalid.getEncoded(ASN1Encoding.DER))
                assertEquals(OfflineCmsStatus.INVALID, check.integrity.status)
            }
        }
    }

    private fun verifyIndependent(cms: ByteArray, data: ByteArray, packaging: CadesPackaging, expected: Int) {
        val outer = CMSSignedData(cms)
        assertArrayEquals(cms, outer.getEncoded(ASN1Encoding.DER))
        val document = if (packaging == CadesPackaging.DETACHED) {
            assertNull(outer.signedContent)
            CMSSignedData(CMSProcessableByteArray(data), cms)
        } else {
            assertArrayEquals(data, outer.signedContent.content as ByteArray)
            outer
        }
        val certs = document.certificates.getMatches(null)
        assertEquals(expected, document.signerInfos.size())
        for (signer in document.signerInfos.signers) {
            val cert = certs.single(signer.sid::match)
            assertTrue(signer.verify(JcaSimpleSignerInfoVerifierBuilder().build(cert)))
            val attr = signer.signedAttributes[PKCSObjectIdentifiers.id_aa_signingCertificateV2]
            val reference = SigningCertificateV2.getInstance(attr.attrValues.getObjectAt(0)).certs.single()
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(cert.encoded), reference.certHash)
        }
    }

    private fun assertPreserved(before: ByteArray, after: ByteArray) {
        val original = cmsData(before)
        val combined = cmsData(after)
        assertEquals(original.signerInfos.size() + 1, combined.signerInfos.size())
        assertArrayEquals(
            original.encapContentInfo.getEncoded(ASN1Encoding.DER),
            combined.encapContentInfo.getEncoded(ASN1Encoding.DER),
        )
        assertSubset(original.signerInfos, combined.signerInfos)
        assertSubset(original.certificates, combined.certificates)
        assertSubset(original.digestAlgorithms, combined.digestAlgorithms)
    }

    private fun assertSubset(source: ASN1Set, result: ASN1Set) {
        val entries = result.map { it.toASN1Primitive().getEncoded(ASN1Encoding.DER) }
        for (value in source) {
            val bytes = value.toASN1Primitive().getEncoded(ASN1Encoding.DER)
            assertTrue(entries.any { it.contentEquals(bytes) })
        }
    }

    private fun cmsData(bytes: ByteArray): SignedData =
        SignedData.getInstance(CMSSignedData(bytes).toASN1Structure().content)

    private fun CadesWrite.bytes(): ByteArray {
        assertTrue(toString(), this is CadesWrite.Signed)
        return (this as CadesWrite.Signed).signature.use { it.withBytes(ByteArray::copyOf) }
    }

    private fun assertRefused(reason: CadesFailure, result: CadesWrite) {
        assertEquals(CadesWrite.Refused(reason), result)
    }

    private fun CadesPackaging.original(bytes: ByteArray) = bytes.takeIf { this == CadesPackaging.DETACHED }

    private fun OfflineCmsSignerMaterial.identity(): UnlockedIdentity {
        val summary = CertificateSummary(
            "Test",
            "Test",
            certificate.notBefore.toInstant(),
            certificate.notAfter.toInstant(),
        )
        return UnlockedIdentity(keyPair.private, certificate, listOf(certificate), summary)
    }

    private class CountingGate(private val onAccess: () -> Unit = {}) : PrivateKeyAccessGate {
        var calls = 0

        override fun <T> access(privateKey: PrivateKey, block: (PrivateKey) -> T): T {
            calls++
            onAccess()
            return block(privateKey)
        }
    }
}
