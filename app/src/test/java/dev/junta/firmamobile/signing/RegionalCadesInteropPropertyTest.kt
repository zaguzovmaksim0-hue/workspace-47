package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionalCadesInteropPropertyTest {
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
        val cases = listOf(
            syntheticIdentity() to SigningAlgorithm.SHA256_WITH_RSA,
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
        val material = CadesDetachedCodec.createPreSign(
            content, content.size, identity.chain, validClock(identity), signingAlgorithm = algorithm,
        )
        try {
            val signed = JcaLocalSignatureEngine().sign(material.signedAttributes, identity, algorithm)
                as LocalSignatureResult.Success
            signed.signature.use { signature ->
                val result = signature.withBytes {
                    CadesDetachedCodec.complete(
                        material.placeholderCms, material.detachedContent, content.size,
                        material.signingCertificateFingerprint, it, signingAlgorithm = algorithm,
                    )
                }
                try {
                    assertCmsEvidence(CMSSignedData(CMSProcessableByteArray(content), result), identity)
                } finally {
                    result.fill(0)
                }
            }
        } finally {
            material.placeholderCms.fill(0)
            material.detachedContent.fill(0)
            material.signedAttributes.fill(0)
            material.signingCertificateFingerprint.fill(0)
        }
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
