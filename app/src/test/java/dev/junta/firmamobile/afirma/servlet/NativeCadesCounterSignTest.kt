package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.PrivateKeyAccessGate
import java.security.PrivateKey
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
import dev.junta.firmamobile.signing.OpaqueRsaFixture
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.time.Clock
import java.time.Duration
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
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
            val alg = SigningAlgorithm.entries.filter { it.name.endsWith("_RSA") }.random(random)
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

    @Test fun ecCurvesPreserveRsaHistoryAndPermitCounterSignatures() {
        val curves = listOf("secp256r1", "secp384r1", "secp521r1")
        val ecAlgorithms = listOf(SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA, SigningAlgorithm.SHA512_WITH_ECDSA)
        val rsaAlgorithms = listOf(SigningAlgorithm.SHA256_WITH_RSA,
            SigningAlgorithm.SHA384_WITH_RSA, SigningAlgorithm.SHA512_WITH_RSA)
        for (index in curves.indices) {
            val identity = syntheticEcIdentity(curves[index])
            val ec = ecAlgorithms[index]
            for (detached in listOf(false, true)) {
                val prior = f.signed(detached, rsaAlgorithms[index])
                val co = bytes(NativeCadesCoSignEngine(f.clock).cosign(prior, identity, ec))
                val counter = bytes(NativeCadesCounterSignEngine(f.clock).countersign(
                    prior, identity, ec, NativeCounterSignTarget.LEAFS))
                try {
                    assertEquals(2, verifyAll(co, f.data, detached))
                    assertEquals(2, verifyAll(counter, f.data, detached))
                    val root = CMSSignedData(counter).signerInfos.signers.single()
                    assertEquals(NativeCadesEngine.digestOid(ec), root.counterSignatures.signers.single().digestAlgOID)
                } finally { prior.fill(0); co.fill(0); counter.fill(0) }
            }
        }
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

    @Test fun multipleCounterAttributesAndSupportedDigestSupersetPreserveEverySibling() {
        val before = f.signed(false)
        val variants = listOf(SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA512_WITH_RSA).mapIndexed { index, alg ->
            bytes(NativeCadesCounterSignEngine(Clock.offset(f.clock, Duration.ofSeconds(index.toLong())))
                .countersign(before, f.second.identity, alg, NativeCounterSignTarget.LEAFS))
        }
        val template = CMSSignedData(variants.first()).signerInfos.signers.single().toASN1Structure()
        val children = variants.map { CMSSignedData(it).signerInfos.signers.single()
            .counterSignatures.signers.single().toASN1Structure() }
        val timestamp = timestamp(template.encryptedDigest.octets)
        val random = Random(0x5652)
        repeat(12) {
            val ordered = children.shuffled(random)
            val split = random.nextInt(1, ordered.size)
            val attrs = listOf(timestamp,
                Attribute(CMSAttributes.counterSignature, DERSet(ordered.take(split).toTypedArray())),
                Attribute(CMSAttributes.counterSignature, DERSet(ordered.drop(split).toTypedArray())))
            val root = SignerInfo(template.sid, template.digestAlgorithm, template.authenticatedAttributes,
                template.digestEncryptionAlgorithm, template.encryptedDigest, DERSet(attrs.toTypedArray()))
            val old = SignedData.getInstance(CMSSignedData(variants.first()).toASN1Structure().content)
            val declared = DERSet(arrayOf(template.digestAlgorithm, children.last().digestAlgorithm))
            val input = ContentInfo(PKCSObjectIdentifiers.signedData, SignedData(declared, old.encapContentInfo,
                old.certificates, old.crLs, DERSet(root))).encoded
            checkNotNull(NativeCadesHistory.inspect(input, NativeCadesEngine.MAX_INPUT_BYTES)).use {
                assertEquals(4, it.counts.total)
                assertEquals(3, it.counts.leaves)
            }
            val engine = NativeCadesCounterSignEngine(Clock.offset(f.clock, Duration.ofSeconds(10)))
            val target = if (random.nextBoolean()) NativeCounterSignTarget.LEAFS else NativeCounterSignTarget.TREE
            val count = if (target == NativeCounterSignTarget.LEAFS) 3 else 4
            assertEquals(count, engine.preflight(input, algorithm, NativeCounterSignOptions(target)))
            val output = bytes(engine.countersign(input, f.first.identity, algorithm, target))
            assertEquals(4 + count, verifyAll(output, f.data, false))
            val after = CMSSignedData(output).signerInfos.signers.single()
            assertArrayEquals(timestamp.getEncoded(ASN1Encoding.DER),
                after.unsignedAttributes[timestamp.attrType].getEncoded(ASN1Encoding.DER))
            val actual = after.counterSignatures.signers.map { it.signature.toList() }
            assertTrue(children.all { it.encryptedDigest.octets.toList() in actual })
            val missing = ContentInfo(PKCSObjectIdentifiers.signedData, SignedData(
                DERSet(children.last().digestAlgorithm), old.encapContentInfo,
                old.certificates, old.crLs, DERSet(root))).encoded
            assertNull(NativeCadesHistory.inspect(missing, NativeCadesEngine.MAX_INPUT_BYTES))
        }
    }

    @Test fun unsignedEvidenceAndUnknownAttributesFailClosedAtEveryTreeLevel() = OpaqueRsaFixture.use { key ->
        val before = f.signed(false)
        val counter = bytes(NativeCadesCounterSignEngine(f.clock).countersign(
            before, f.second.identity, algorithm, NativeCounterSignTarget.LEAFS))
        val root = CMSSignedData(counter).signerInfos.signers.single()
        val child = root.counterSignatures.signers.single().toASN1Structure()
        val random = Random(0x15A110)
        val evidence = listOf("1.2.840.113549.1.9.16.2.48", "0.4.0.1733.2.4",
            "1.2.840.113549.1.9.16.2.27", "1.2.840.113549.1.9.16.2.23",
            "1.2.840.113549.1.9.16.2.24", "1.2.3.4.5")
        var accesses = 0
        val guarded = key.identity.gatedBy(object : PrivateKeyAccessGate {
            override fun <T> access(privateKey: PrivateKey, block: (PrivateKey) -> T): T {
                accesses++
                error("Unsupported unsigned attributes must never access the signing key")
            }
        })
        try {
            val oids = evidence + List(32) { "1.3.6.1.4.1.55555.${random.nextInt(1, 1000000)}" }
            for (oid in oids) {
                val attribute = Attribute(ASN1ObjectIdentifier(oid),
                    DERSet(DEROctetString(random.nextBytes(random.nextInt(1, 32)))))
                for (nested in listOf(false, true)) {
                    val changed = if (nested) {
                        NativeCadesCounterHistory.withChildren(root, listOf(withUnsigned(child, attribute)))
                    } else withUnsigned(root.toASN1Structure(), attribute)
                    val input = replace(counter, changed)
                    try {
                        assertNull("oid=$oid nested=$nested",
                            NativeCadesHistory.inspect(input, NativeCadesEngine.MAX_INPUT_BYTES))
                        assertTrue(NativeCadesCounterSignEngine(f.clock).countersign(
                            input, guarded, algorithm, NativeCounterSignTarget.LEAFS) is LocalSignatureResult.Failure)
                        assertTrue(NativeCadesCoSignEngine(f.clock).cosign(
                            input, guarded, algorithm) is LocalSignatureResult.Failure)
                        val request = NativeCadesCoSignRequestTest.request(input)
                        assertEquals(AfirmaServletParseResult.Invalid("invalid_local_cosign"),
                            AfirmaServletInvocationParser.parse(request, NativeCadesCoSignRequestTest.SOURCE))
                        assertEquals(AfirmaServletParseResult.Invalid("invalid_local_countersign"),
                            AfirmaServletInvocationParser.parse(request.replace("afirma://cosign", "afirma://countersign"),
                                NativeCadesCoSignRequestTest.SOURCE))
                    } finally { input.fill(0) }
                }
            }
            assertEquals(0, accesses)
            assertEquals(0, key.initializations.get())
        } finally { before.fill(0); counter.fill(0) }
    }

    @Test fun cryptographicallyValidTimestampForDifferentSignatureIsRejectedBeforeKeyUse() =
        OpaqueRsaFixture.use { key ->
            val before = f.signed(false)
            val root = CMSSignedData(before).signerInfos.signers.single().toASN1Structure()
            val wrongImprint = timestamp(byteArrayOf(1, 2, 3))
            val decorated = replace(before, withUnsigned(root, wrongImprint))
            try {
                assertNull(NativeCadesHistory.inspect(decorated, NativeCadesEngine.MAX_INPUT_BYTES))
                assertTrue(NativeCadesCounterSignEngine(f.clock).countersign(
                    decorated, key.identity, algorithm, NativeCounterSignTarget.LEAFS) is LocalSignatureResult.Failure)
                assertTrue(NativeCadesCoSignEngine(f.clock).cosign(
                    decorated, key.identity, algorithm) is LocalSignatureResult.Failure)
                assertEquals(0, key.initializations.get())
            } finally { before.fill(0); decorated.fill(0) }
        }

    private fun withUnsigned(old: SignerInfo, attribute: Attribute): SignerInfo {
        val existing = old.unauthenticatedAttributes
        val attributes = (0 until (existing?.size() ?: 0)).map { existing!!.getObjectAt(it) } + attribute
        return SignerInfo(old.sid, old.digestAlgorithm, old.authenticatedAttributes,
            old.digestEncryptionAlgorithm, old.encryptedDigest, DERSet(attributes.toTypedArray()))
    }

    @Test fun outputDepthOverflowFailsBeforeAnyPrivateKeyInitialization() = OpaqueRsaFixture.use { key ->
        var prior = f.signed(false)
        val options = NativeCounterSignOptions(NativeCounterSignTarget.LEAFS)
        var rejected = false
        for (index in 1 until NativeCadesHistory.MAX_SIGNERS) {
            val engine = NativeCadesCounterSignEngine(Clock.offset(f.clock, Duration.ofSeconds(index.toLong())))
            if (engine.preflight(prior, algorithm, options) == null) {
                val count = checkNotNull(NativeCadesHistory.inspect(prior, NativeCadesEngine.MAX_INPUT_BYTES))
                    .use { it.counts.total }
                assertTrue("Must be depth, not signer count", count < NativeCadesHistory.MAX_SIGNERS)
                assertTrue(engine.countersign(prior, key.identity, algorithm, options) is LocalSignatureResult.Failure)
                assertEquals(0, key.initializations.get())
                rejected = true
                break
            }
            val next = bytes(engine.countersign(prior, f.second.identity, algorithm, options))
            prior.fill(0)
            prior = next
        }
        prior.fill(0)
        assertTrue("Expected an output depth rejection within the total signer budget", rejected)
    }

    private fun timestamp(signature: ByteArray): Attribute {
        val provider = BundledBouncyCastle.provider
        val now = f.clock.instant()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Synthetic timestamp authority")
        val certificateSigner = JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.private)
        val certificate = JcaX509v3CertificateBuilder(name, BigInteger.ONE,
            Date.from(now.minusSeconds(60)), Date.from(now.plusSeconds(600)), name, pair.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(certificateSigner)
        val digests = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
        val signingTime = Attribute(CMSAttributes.signingTime,
            DERSet(org.bouncycastle.asn1.cms.Time(Date.from(now))))
        val signer = JcaSignerInfoGeneratorBuilder(digests).setSignedAttributeGenerator(
            org.bouncycastle.cms.DefaultSignedAttributeTableGenerator(
                org.bouncycastle.asn1.cms.AttributeTable(signingTime))).build(
            JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.private), certificate)
        val generator = TimeStampTokenGenerator(signer, digests.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier("1.2.3.4.5")).apply { addCertificates(CollectionStore(listOf(certificate))) }
        val imprint = MessageDigest.getInstance("SHA-256").digest(signature)
        val request = TimeStampRequestGenerator().apply { setCertReq(true) }
            .generate(NISTObjectIdentifiers.id_sha256, imprint)
        val token = generator.generate(request, BigInteger.ONE, Date.from(now))
        token.validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(certificate))
        return Attribute(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken,
            DERSet(token.toCMSSignedData().toASN1Structure()))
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
