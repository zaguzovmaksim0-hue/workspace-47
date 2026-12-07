package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.OpaqueRsaFixture
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.time.Clock
import java.time.Duration
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.junit.Assert.*
import org.junit.Test

class NativeCadesCounterSignTest {
    private val f get() = NativeCadesCoSignFixtures
    private val algorithm = SigningAlgorithm.SHA256_WITH_RSA

    @Test fun seededCoAndCounterSignPreserveEveryPriorSignatureAndRejectTampering() {
        val random = Random(0x15C0)
        repeat(400) { index ->
            val payload = random.nextBytes(random.nextInt(1, 257))
            val detached = random.nextBoolean()
            val alg = SigningAlgorithm.entries.random(random)
            val before = bytes(NativeCadesEngine(clock = f.clock).sign(payload, f.first.identity, alg, detached))
            val old = CMSSignedData(before).signerInfos.signers.single()
            val counter = index % 2 == 0
            val after = bytes(if (counter) NativeCadesCounterSignEngine(f.clock).countersign(
                before, f.second.identity, alg, NativeCounterSignTarget.LEAFS)
            else NativeCadesCoSignEngine(f.clock).cosign(before, f.second.identity, alg))
            try {
                assertEquals(detached, CMSSignedData(after).signedContent == null)
                assertEquals(2, verifyAll(after, payload, detached))
                val original = CMSSignedData(after).signerInfos.signers.single { it.sid == old.sid }
                assertArrayEquals(record(old), record(original))
                assertEquals(if (counter) 1 else 0, original.counterSignatures.size())
                val corrupt = corruptRoot(before, random)
                try {
                    assertTrue(NativeCadesCounterSignEngine(f.clock).countersign(
                        corrupt, f.second.identity, alg, NativeCounterSignTarget.LEAFS) is LocalSignatureResult.Failure)
                    assertTrue(NativeCadesCoSignEngine(f.clock).cosign(corrupt, f.second.identity, alg) is LocalSignatureResult.Failure)
                } finally { corrupt.fill(0) }
            } finally { payload.fill(0); before.fill(0); after.fill(0) }
        }
        assertEquals(0, f.first.encodedReads.get())
        assertEquals(0, f.second.encodedReads.get())
    }

    @Test fun treeAndLeafScopesUseTheExistingTreeRatherThanRecursingIntoNewChildren() {
        val first = f.signed(false)
        val parallel = bytes(NativeCadesCoSignEngine(f.clock).cosign(first, f.second.identity, algorithm))
        val counter = bytes(NativeCadesCounterSignEngine(f.clock).countersign(
            parallel, f.first.identity, algorithm, NativeCounterSignTarget.LEAFS))
        try {
            assertEquals(4, verifyAll(counter, f.data, false))
            val later = NativeCadesCounterSignEngine(Clock.offset(f.clock, Duration.ofSeconds(2)))
            val leaves = bytes(later.countersign(counter, f.second.identity, algorithm, NativeCounterSignTarget.LEAFS))
            val tree = bytes(later.countersign(counter, f.second.identity, algorithm, NativeCounterSignTarget.TREE))
            try {
                assertEquals(6, verifyAll(leaves, f.data, false))
                assertEquals(8, verifyAll(tree, f.data, false))
                for (root in CMSSignedData(leaves).signerInfos.signers) {
                    assertEquals(1, root.counterSignatures.size())
                    assertEquals(1, root.counterSignatures.signers.single().counterSignatures.size())
                }
                for (root in CMSSignedData(tree).signerInfos.signers) {
                    assertEquals(2, root.counterSignatures.size())
                    assertEquals(listOf(0, 1), root.counterSignatures.signers.map { it.counterSignatures.size() }.sorted())
                }
                assertTrue(later.countersign(tree, f.second.identity, algorithm,
                    NativeCounterSignTarget.LEAFS) is LocalSignatureResult.Failure)
            } finally { leaves.fill(0); tree.fill(0) }
            val combined = bytes(NativeCadesCoSignEngine(Clock.offset(f.clock, Duration.ofSeconds(3)))
                .cosign(counter, f.second.identity, algorithm))
            try {
                assertEquals(5, verifyAll(combined, f.data, false))
                val preserved = CMSSignedData(combined).signerInfos.signers.map { it.toASN1Structure().getEncoded(ASN1Encoding.DER).toList() }
                for (root in CMSSignedData(counter).signerInfos.signers) {
                    assertTrue(root.toASN1Structure().getEncoded(ASN1Encoding.DER).toList() in preserved)
                }
            } finally { combined.fill(0) }
        } finally { first.fill(0); parallel.fill(0); counter.fill(0) }
    }

    @Test fun unsupportedNamedScopeAndCorruptNestedSignerFailBeforePrivateKeyUse() = OpaqueRsaFixture.use { key ->
        val before = f.signed(true)
        val counter = bytes(NativeCadesCounterSignEngine(f.clock).countersign(
            before, f.second.identity, algorithm, NativeCounterSignTarget.LEAFS))
        val root = CMSSignedData(counter).signerInfos.signers.single()
        val child = root.counterSignatures.signers.single().toASN1Structure()
        val damaged = changedSignature(child, 0)
        val corrupt = replace(counter, NativeCadesCounterHistory.withChildren(root, listOf(damaged)))
        try {
            val engine = NativeCadesCounterSignEngine(f.clock)
            assertTrue(engine.countersign(before, key.identity, algorithm, NativeCounterSignTarget.SIGNERS) is LocalSignatureResult.Failure)
            assertTrue(engine.countersign(corrupt, key.identity, algorithm, NativeCounterSignTarget.LEAFS) is LocalSignatureResult.Failure)
            assertTrue(NativeCadesCoSignEngine(f.clock).cosign(corrupt, key.identity, algorithm) is LocalSignatureResult.Failure)
            assertEquals(0, key.initializations.get())
        } finally { before.fill(0); counter.fill(0); corrupt.fill(0) }
    }

    private fun record(signer: SignerInformation) = NativeCadesCounterHistory.withChildren(signer, emptyList()).getEncoded(ASN1Encoding.DER)

    private fun verifyAll(encoded: ByteArray, payload: ByteArray, detached: Boolean): Int {
        val cms = if (detached) CMSSignedData(CMSProcessableByteArray(payload), encoded) else CMSSignedData(encoded)
        if (!detached) assertArrayEquals(payload, cms.signedContent.content as ByteArray)
        val pending = ArrayDeque(cms.signerInfos.signers)
        var verified = 0
        while (pending.isNotEmpty()) {
            val signer = pending.removeFirst()
            val certificate = cms.certificates.getMatches(null).filter(signer.sid::match).single()
            assertTrue(signer.verify(JcaSimpleSignerInfoVerifierBuilder().build(certificate)))
            verified++
            pending.addAll(signer.counterSignatures.signers)
        }
        return verified
    }

    private fun corruptRoot(input: ByteArray, random: Random): ByteArray {
        val old = CMSSignedData(input).signerInfos.signers.single().toASN1Structure()
        return replace(input, changedSignature(old, random.nextInt(old.encryptedDigest.octets.size)))
    }

    private fun changedSignature(old: SignerInfo, index: Int): SignerInfo {
        val bad = old.encryptedDigest.octets.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
        return SignerInfo(old.sid, old.digestAlgorithm, old.authenticatedAttributes,
            old.digestEncryptionAlgorithm, DEROctetString(bad), old.unauthenticatedAttributes)
    }

    private fun replace(input: ByteArray, signer: SignerInfo): ByteArray {
        val old = SignedData.getInstance(CMSSignedData(input).toASN1Structure().content)
        return ContentInfo(PKCSObjectIdentifiers.signedData, SignedData(old.digestAlgorithms, old.encapContentInfo,
            old.certificates, old.crLs, DERSet(signer))).encoded
    }

    private fun bytes(result: LocalSignatureResult): ByteArray {
        assertTrue(result.toString(), result is LocalSignatureResult.Success)
        return (result as LocalSignatureResult.Success).signature.use { it.withBytes(ByteArray::copyOf) }
    }
}
