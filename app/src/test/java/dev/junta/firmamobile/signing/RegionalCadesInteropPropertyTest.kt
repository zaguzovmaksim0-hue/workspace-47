package dev.junta.firmamobile.signing

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifierTest
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import java.util.Calendar
import java.util.TimeZone
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.operator.DefaultDigestAlgorithmIdentifierFinder
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class RegionalCadesInteropPropertyTest {
    private val rsaSha2 = listOf(
        SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA384_WITH_RSA, SigningAlgorithm.SHA512_WITH_RSA,
    )

    @Test
    fun namedCurveRoundTripAndCertificateBinding() {
        val identity = syntheticEcIdentity("secp256r1")
        assertCodecRoundTrip(identity, SigningAlgorithm.SHA256_WITH_ECDSA, byteArrayOf(1, 2, 3))
        assertFalse(runCatching {
            CadesDetachedCodec.createPreSign(
                byteArrayOf(1), 1, identity.chain, validClock(identity),
                signingAlgorithm = SigningAlgorithm.SHA384_WITH_ECDSA,
            )
        }.isSuccess)
    }

    @Test
    fun seededDetachedRoundTripsAcrossAllSupportedKeyFamilies() {
        val random = Random(704719)
        val rsa = syntheticIdentity()
        val cases = listOf(
            rsa to SigningAlgorithm.SHA1_WITH_RSA,
            rsa to SigningAlgorithm.SHA256_WITH_RSA,
            rsa to SigningAlgorithm.SHA384_WITH_RSA,
            rsa to SigningAlgorithm.SHA512_WITH_RSA,
            syntheticEcIdentity("secp256r1") to SigningAlgorithm.SHA256_WITH_ECDSA,
            syntheticEcIdentity("secp384r1") to SigningAlgorithm.SHA384_WITH_ECDSA,
            syntheticEcIdentity("secp521r1") to SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for ((identity, algorithm) in cases.shuffled(random)) {
            repeat(4) { assertCodecRoundTrip(identity, algorithm, random.nextBytes(random.nextInt(1, 257))) }
        }
    }

    @Test
    fun issuerOnlyAndRepeatedLeafChainsStillIncludeExactlyOneSelectedLeaf() {
        val identity = issuedSyntheticIdentity()
        val issuers = identity.chain.filterNot { it == identity.certificate }
        assertTrue(issuers.isNotEmpty())
        assertChain(identity, issuers)
        assertChain(identity, identity.chain + identity.chain)
        val random = Random(708593)
        repeat(12) {
            val picked = List(random.nextInt(1, 10)) { identity.chain.random(random) }
            assertChain(identity, picked)
        }
    }

    @Test
    fun signingCertificateV2MustBindTheSelectedLeafNotMerelyBePresent() {
        val holder = X509CertificateHolder(syntheticIdentity().certificate.encoded)
        val hash = MessageDigest.getInstance("SHA-256").digest(holder.encoded)
        fun isBound(candidate: ByteArray): Boolean = runCatching {
            val oid = PKCSObjectIdentifiers.id_aa_signingCertificateV2
            val attribute = Attribute(oid, DERSet(SigningCertificateV2(ESSCertIDv2(candidate))))
            CadesDetachedCodec.requireSigningCertificateBinding(
                AttributeTable(attribute), holder, NISTObjectIdentifiers.id_sha256.id,
            )
        }.isSuccess
        assertTrue(isBound(hash))
        assertFalse(isBound(ByteArray(hash.size)))
        val random = Random(758281)
        repeat(32) {
            val altered = hash.copyOf()
            val index = random.nextInt(altered.size)
            altered[index] = (altered[index].toInt() xor random.nextInt(1, 256)).toByte()
            assertFalse(isBound(altered))
        }
    }

    @Test
    fun sha2RsaCmsIsCanonicalAndVerifiesOfflineForEveryDigest() {
        val identity = syntheticIdentity()
        for (algorithm in rsaSha2) {
            assertCodecRoundTrip(identity, algorithm, byteArrayOf(7, 4, 2))
        }
    }

    @Test
    fun canonicalCmsCanBeEmbeddedInPadesAndVerifiedOffline() {
        val identity = syntheticIdentity()
        val clock = validClock(identity)
        for (algorithm in rsaSha2) {
            PDDocument.load(OfflinePadesVerifierTest.fixture()).use { document ->
                SignatureOptions().use { options ->
                    val signature = PDSignature().apply {
                        setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                        setSubFilter(PDSignature.SUBFILTER_ETSI_CADES_DETACHED)
                        signDate = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                            timeInMillis = clock.millis()
                        }
                    }
                    options.setPreferredSignatureSize(8192)
                    document.addSignature(signature, options)
                    ByteArrayOutputStream().use { output ->
                        val external = document.saveIncrementalForExternalSigning(output)
                        val content = external.content.use { it.readBytes() }
                        val cms = signCms(identity, algorithm, content)
                        try {
                            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, content).status)
                            external.setSignature(cms)
                            val verified = OfflinePadesVerifier.verify(output.toByteArray())
                            assertEquals(OfflineCmsStatus.VERIFIED, verified.status)
                            assertEquals(1, verified.verifiedSigners)
                        } finally {
                            cms.fill(0)
                            content.fill(0)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun fullCompletionRejectsWrongSelectedCertificateKeyAndContent() {
        val identity = syntheticIdentity()
        val other = freshSyntheticIdentity()
        assertRejectedCompletion(identity, other, SigningAlgorithm.SHA256_WITH_RSA, byteArrayOf(4, 5, 6), 1)
    }

    @Test
    fun seededCompletionRejectsMismatchedIdentityAndChangedContentAcrossDigests() {
        val random = Random(174029)
        val identity = syntheticIdentity()
        val other = freshSyntheticIdentity()
        val algorithms = rsaSha2 + SigningAlgorithm.SHA1_WITH_RSA
        for (algorithm in algorithms.shuffled(random)) {
            repeat(3) {
                val content = random.nextBytes(random.nextInt(1, 128))
                assertRejectedCompletion(identity, other, algorithm, content, random.nextInt(content.size))
            }
        }
    }

    @Test
    fun bindingAcceptsExactlyOneEssV2AndNoLegacyEssV1() {
        val holder = X509CertificateHolder(syntheticIdentity().certificate.encoded)
        val v2 = PKCSObjectIdentifiers.id_aa_signingCertificateV2
        val v1 = PKCSObjectIdentifiers.id_aa_signingCertificate
        val attr = Attribute(v2, DERSet(SigningCertificateV2(ESSCertIDv2(
            MessageDigest.getInstance("SHA-256").digest(holder.encoded),
        ))))
        for (entries in listOf(listOf(attr, attr), listOf(attr, Attribute(v1, DERSet())))) {
            val vector = ASN1EncodableVector().apply { entries.forEach { add(it) } }
            assertThrows(Exception::class.java) {
                CadesDetachedCodec.requireSigningCertificateBinding(
                    AttributeTable(vector), holder, NISTObjectIdentifiers.id_sha256.id,
                )
            }
        }
    }

    private fun assertRejectedCompletion(
        identity: UnlockedIdentity,
        other: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        content: ByteArray,
        changeIndex: Int,
    ) {
        val material = CadesDetachedCodec.createPreSign(
            content, content.size, identity.chain, validClock(identity), signingAlgorithm = algorithm,
        )
        try {
            val engine = JcaLocalSignatureEngine()
            val actual = engine.sign(material.signedAttributes, identity, algorithm) as LocalSignatureResult.Success
            val wrong = engine.sign(material.signedAttributes, other, algorithm) as LocalSignatureResult.Success
            val mismatched = other.withPrivateKey {
                UnlockedIdentity(it, identity.certificate, identity.chain, identity.summary)
            }
            assertTrue(engine.sign(material.signedAttributes, mismatched, algorithm) is LocalSignatureResult.Failure)
            val alteredContent = content.copyOf().apply {
                this[changeIndex] = (this[changeIndex].toInt() xor 1).toByte()
            }
            val wrongFingerprint = MessageDigest.getInstance("SHA-256").digest(other.certificate.encoded)
            actual.signature.use { signed ->
                signed.withBytes { bytes ->
                    assertThrows(Exception::class.java) {
                        CadesDetachedCodec.complete(
                            material.placeholderCms, content, content.size, wrongFingerprint, bytes,
                            signingAlgorithm = algorithm,
                        )
                    }
                    assertThrows(Exception::class.java) {
                        CadesDetachedCodec.complete(
                            material.placeholderCms, alteredContent, content.size,
                            material.signingCertificateFingerprint, bytes, signingAlgorithm = algorithm,
                        )
                    }
                }
            }
            wrong.signature.use { signed ->
                signed.withBytes { bytes ->
                    assertThrows(Exception::class.java) {
                        CadesDetachedCodec.complete(
                            material.placeholderCms, content, content.size,
                            material.signingCertificateFingerprint, bytes, signingAlgorithm = algorithm,
                        )
                    }
                }
            }
        } finally {
            clearMaterial(material)
        }
    }

    private fun assertChain(source: UnlockedIdentity, supplied: List<X509Certificate>) {
        val identity = source.withPrivateKey {
            UnlockedIdentity(it, source.certificate, supplied, source.summary)
        }
        val content = byteArrayOf(1, 8, 3)
        val signer = BouncyCastleCadesSigner(clock = validClock(identity))
        val signed = signer.signDetached(content, identity, SigningAlgorithm.SHA256_WITH_RSA) as LocalSignatureResult.Success
        signed.signature.use { value ->
            value.withBytes {
                val cms = CMSSignedData(CMSProcessableByteArray(content), it)
                assertEquals((listOf(source.certificate) + supplied).distinct().size, cms.certificates.getMatches(null).size)
                assertCmsEvidence(cms, identity)
            }
        }
    }

    private fun assertCodecRoundTrip(identity: UnlockedIdentity, algorithm: SigningAlgorithm, content: ByteArray) {
        val result = signCms(identity, algorithm, content)
        try {
            val cms = CMSSignedData(CMSProcessableByteArray(content), result)
            assertCmsEvidence(cms, identity)
            val signer = cms.signerInfos.signers.single()
            val expected = DefaultSignatureAlgorithmIdentifierFinder().find(algorithm.jcaName())
            assertEquals(DefaultDigestAlgorithmIdentifierFinder().find(expected).algorithm.id, signer.digestAlgOID)
            assertTrue(signer.encryptionAlgOID == expected.algorithm.id ||
                (algorithm.ecAlgorithm() == null && signer.encryptionAlgOID == PKCSObjectIdentifiers.rsaEncryption.id))
            assertArrayEquals(result, ASN1Primitive.fromByteArray(result).getEncoded(ASN1Encoding.DER))
            // Legacy SHA-1 remains a regional signing profile, not an offline verification profile.
            if (algorithm != SigningAlgorithm.SHA1_WITH_RSA) {
                val verified = OfflineCmsVerifier.verify(result, content)
                assertEquals(OfflineCmsStatus.VERIFIED, verified.status)
                assertEquals(1, verified.verifiedSigners)
            }
        } finally {
            result.fill(0)
        }
    }

    private fun signCms(identity: UnlockedIdentity, algorithm: SigningAlgorithm, content: ByteArray): ByteArray {
        val material = CadesDetachedCodec.createPreSign(
            content, content.size, identity.chain, validClock(identity), signingAlgorithm = algorithm,
        )
        try {
            assertArrayEquals(material.placeholderCms,
                ASN1Primitive.fromByteArray(material.placeholderCms).getEncoded(ASN1Encoding.DER))
            val signed = JcaLocalSignatureEngine().sign(material.signedAttributes, identity, algorithm)
                as LocalSignatureResult.Success
            return signed.signature.use { signature ->
                signature.withBytes {
                    CadesDetachedCodec.complete(
                        material.placeholderCms, material.detachedContent, content.size,
                        material.signingCertificateFingerprint, it, signingAlgorithm = algorithm,
                    )
                }
            }
        } finally {
            clearMaterial(material)
        }
    }

    private fun clearMaterial(material: CadesPreSignMaterial) {
        material.placeholderCms.fill(0)
        material.detachedContent.fill(0)
        material.signedAttributes.fill(0)
        material.signingCertificateFingerprint.fill(0)
    }

    private fun assertCmsEvidence(cms: CMSSignedData, identity: UnlockedIdentity) {
        assertTrue(cms.isDetachedSignature)
        val signer = cms.signerInfos.signers.single()
        val holder = cms.certificates.getMatches(null).single(signer.sid::match)
        assertArrayEquals(identity.certificate.encoded, holder.encoded)
        val attr = signer.signedAttributes[PKCSObjectIdentifiers.id_aa_signingCertificateV2]
        val binding = SigningCertificateV2.getInstance(attr.attrValues.getObjectAt(0))
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(holder.encoded), binding.certs.first().certHash)
        assertTrue(signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(BundledBouncyCastle.provider).build(holder)))
    }

    private fun validClock(identity: UnlockedIdentity): Clock =
        Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
}
