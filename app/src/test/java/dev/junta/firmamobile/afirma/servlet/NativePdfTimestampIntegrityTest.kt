package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.BERSequence
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampToken
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePdfTimestampIntegrityTest {
    private val provider = BundledBouncyCastle.provider
    private val rsaTsa by lazy { createTsa(null, "SHA256withRSA") }
    private val p256Tsa by lazy { createTsa("secp256r1", "SHA256withECDSA") }
    private val p384Tsa by lazy { createTsa("secp384r1", "SHA384withECDSA") }
    private val p521Tsa by lazy { createTsa("secp521r1", "SHA512withECDSA") }

    @Test
    fun verifiesValidRsaAndSupportedEcTimestampsAndPreservesCallerBuffers() {
        val revision = "PDF revision payload v1".toByteArray(Charsets.UTF_8)
        val cases = listOf(
            rsaTsa to NISTObjectIdentifiers.id_sha256,
            rsaTsa to NISTObjectIdentifiers.id_sha384,
            rsaTsa to NISTObjectIdentifiers.id_sha512,
            p256Tsa to NISTObjectIdentifiers.id_sha256,
            p384Tsa to NISTObjectIdentifiers.id_sha384,
            p521Tsa to NISTObjectIdentifiers.id_sha512,
        )
        for ((tsa, hashOid) in cases) {
            val token = generateToken(tsa, revision, hashOid)
            val tokenCopy = token.copyOf()
            val revCopy = revision.copyOf()
            assertTrue(NativePdfTimestampIntegrity.verify(token, revision))
            assertArrayEquals(tokenCopy, token)
            assertArrayEquals(revCopy, revision)
        }
    }

    @Test
    fun enforcesContentsSizeLimitAndStrictZeroPadding() {
        val revision = "bounded revision".toByteArray(Charsets.UTF_8)
        val token = generateToken(rsaTsa, revision, NISTObjectIdentifiers.id_sha256)
        val exactMax = token + ByteArray(65_536 - token.size)
        assertTrue(NativePdfTimestampIntegrity.verify(exactMax, revision))
        val overMax = token + ByteArray(65_537 - token.size)
        assertFalse(NativePdfTimestampIntegrity.verify(overMax, revision))
        val nonZeroPad = token + byteArrayOf(0, 0, 1)
        assertFalse(NativePdfTimestampIntegrity.verify(nonZeroPad, revision))
        assertFalse(NativePdfTimestampIntegrity.verify(ByteArray(0), revision))
        assertFalse(NativePdfTimestampIntegrity.verify(token.copyOf(token.size - 1), revision))
    }

    @Test
    fun enforcesCertificateCountBoundariesAndSignerCertificateMatching() {
        val revision = "certificate boundary".toByteArray(Charsets.UTF_8)
        val noCertToken = generateToken(rsaTsa, revision, NISTObjectIdentifiers.id_sha256, certs = emptyList())
        assertFalse(NativePdfTimestampIntegrity.verify(noCertToken, revision))

        val extraCerts = List(10) { idx ->
            val dn = X500Name("CN=Extra TSA $idx")
            JcaX509v3CertificateBuilder(
                dn, BigInteger.valueOf(idx + 2L), Date(0), Date(4_102_444_800_000L), dn, rsaTsa.keyPair.public,
            ).build(JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(rsaTsa.keyPair.private))
        }
        val atLimit = generateToken(
            rsaTsa,
            revision,
            NISTObjectIdentifiers.id_sha256,
            certs = listOf(rsaTsa.cert) + extraCerts.take(9),
        )
        assertTrue(NativePdfTimestampIntegrity.verify(atLimit, revision))

        val overLimit = generateToken(
            rsaTsa,
            revision,
            NISTObjectIdentifiers.id_sha256,
            certs = listOf(rsaTsa.cert) + extraCerts,
        )
        assertFalse(NativePdfTimestampIntegrity.verify(overLimit, revision))

        val wrongCertOnly = generateToken(
            rsaTsa,
            revision,
            NISTObjectIdentifiers.id_sha256,
            certs = listOf(extraCerts.first()),
        )
        assertFalse(NativePdfTimestampIntegrity.verify(wrongCertOnly, revision))
    }

    @Test
    fun rejectsNonTstInfoContentNonCanonicalDerTstInfoAndWrongTstVersion() {
        val revision = "canonical tstinfo test".toByteArray(Charsets.UTF_8)
        val validBytes = generateToken(rsaTsa, revision, NISTObjectIdentifiers.id_sha256)
        val validToken = TimeStampToken(CMSSignedData(validBytes))
        val tstDer = validToken.timeStampInfo.encoded

        // Non-TSTInfo CMS SignedData (id-data) must be rejected.
        val plainCms = signEncapsulated(rsaTsa, CMSObjectIdentifiers.data, revision)
        assertFalse(NativePdfTimestampIntegrity.verify(plainCms, revision))

        // Non-canonical BER indefinite-length TSTInfo is accepted by BC TimeStampToken but rejected here.
        val tstSeq = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(tstDer))
        val berTst = BERSequence(tstSeq.toArray()).getEncoded(ASN1Encoding.BER)
        val berCms = signEncapsulated(rsaTsa, PKCSObjectIdentifiers.id_ct_TSTInfo, berTst)
        assertNotNull(TimeStampToken(CMSSignedData(berCms)))
        assertFalse(NativePdfTimestampIntegrity.verify(berCms, revision))

        // TSTInfo with version != 1 must be rejected.
        val v2Vector = ASN1EncodableVector().apply {
            add(ASN1Integer(2))
            for (i in 1 until tstSeq.size()) add(tstSeq.getObjectAt(i))
        }
        val v2Tst = DERSequence(v2Vector).getEncoded(ASN1Encoding.DER)
        val v2Cms = signEncapsulated(rsaTsa, PKCSObjectIdentifiers.id_ct_TSTInfo, v2Tst)
        assertFalse(NativePdfTimestampIntegrity.verify(v2Cms, revision))
    }

    @Test
    fun rejectsUnsupportedEcCurveCurveDigestMismatchAndNonNullEcParameters() {
        val revision = "ecdsa strictness".toByteArray(Charsets.UTF_8)
        val secp256k1 = createTsa("secp256k1", "SHA256withECDSA")
        assertFalse(
            NativePdfTimestampIntegrity.verify(
                generateToken(secp256k1, revision, NISTObjectIdentifiers.id_sha256),
                revision,
            ),
        )
        val p256WithSha384 = createTsa("secp256r1", "SHA384withECDSA")
        assertFalse(
            NativePdfTimestampIntegrity.verify(
                generateToken(p256WithSha384, revision, NISTObjectIdentifiers.id_sha384),
                revision,
            ),
        )
        // Inject explicit ASN.1 NULL parameters into ECDSA digestEncryptionAlgorithm.
        val validEc = generateToken(p256Tsa, revision, NISTObjectIdentifiers.id_sha256)
        assertTrue(NativePdfTimestampIntegrity.verify(validEc, revision))
        val mutatedEc = rewriteSingleSigner(validEc) { signer ->
            SignerInfo(
                signer.sid,
                signer.digestAlgorithm,
                signer.authenticatedAttributes,
                AlgorithmIdentifier(signer.digestEncryptionAlgorithm.algorithm, DERNull.INSTANCE),
                signer.encryptedDigest,
                signer.unauthenticatedAttributes,
            )
        }
        assertFalse(NativePdfTimestampIntegrity.verify(mutatedEc, revision))
    }

    @Test
    fun seededPropertyVerifiesPaddedTokensAndRejectsImprintSignatureAndContainerTampering() {
        // Random(13022) fixes payload bytes, padding sizes, and mutation indices; JCA keys/signatures are ephemeral.
        val rng = Random(13022)
        val signers = listOf(
            rsaTsa to NISTObjectIdentifiers.id_sha256,
            p256Tsa to NISTObjectIdentifiers.id_sha256,
            p384Tsa to NISTObjectIdentifiers.id_sha384,
            p521Tsa to NISTObjectIdentifiers.id_sha512,
        )
        repeat(40) { i ->
            val (tsa, hashOid) = signers[i % signers.size]
            val revision = ByteArray(rng.nextInt(1, 2048)).also { rng.nextBytes(it) }
            val token = generateToken(tsa, revision, hashOid)
            val padLen = rng.nextInt(0, 128)
            val padded = token + ByteArray(padLen)
            val ctx = "iter=$i alg=${tsa.signatureAlgorithm} revLen=${revision.size} padLen=$padLen"
            assertTrue("valid token rejected ($ctx)", NativePdfTimestampIntegrity.verify(padded, revision))

            // 1. Revision mutation -> message imprint mismatch.
            val mutatedRev = revision.copyOf()
            val revIdx = rng.nextInt(mutatedRev.size)
            mutatedRev[revIdx] = (mutatedRev[revIdx].toInt() xor (1 shl rng.nextInt(8))).toByte()
            assertFalse("mutated revision accepted ($ctx revIdx=$revIdx)",
                NativePdfTimestampIntegrity.verify(padded, mutatedRev))

            // 2. Non-zero trailing padding -> container padding check rejects.
            val badPadByte = rng.nextInt(1, 256).toByte()
            val badPad = padded + byteArrayOf(badPadByte)
            assertFalse("non-zero padding accepted ($ctx badPadByte=$badPadByte)",
                NativePdfTimestampIntegrity.verify(badPad, revision))

            // 3. Flip a bit inside SignerInfo.encryptedDigest while keeping DER/CMS container valid.
            var sigIdx = -1
            val badSigToken = rewriteSingleSigner(token) { signer ->
                val sigBytes = signer.encryptedDigest.octets.copyOf()
                sigIdx = rng.nextInt(sigBytes.size)
                sigBytes[sigIdx] = (sigBytes[sigIdx].toInt() xor (1 shl rng.nextInt(8))).toByte()
                SignerInfo(
                    signer.sid,
                    signer.digestAlgorithm,
                    signer.authenticatedAttributes,
                    signer.digestEncryptionAlgorithm,
                    DEROctetString(sigBytes),
                    signer.unauthenticatedAttributes,
                )
            }
            assertNotNull("mutated signature must remain parseable CMS ($ctx sigIdx=$sigIdx)",
                TimeStampToken(CMSSignedData(badSigToken)))
            assertFalse("corrupted cryptographic signature accepted ($ctx sigIdx=$sigIdx)",
                NativePdfTimestampIntegrity.verify(badSigToken, revision))
        }
    }

    private data class TsaFixture(
        val keyPair: KeyPair,
        val cert: X509CertificateHolder,
        val signatureAlgorithm: String,
    )

    private fun rewriteSingleSigner(cmsBytes: ByteArray, transform: (SignerInfo) -> SignerInfo): ByteArray {
        val contentInfo = ContentInfo.getInstance(ASN1Primitive.fromByteArray(cmsBytes))
        val signedData = SignedData.getInstance(contentInfo.content)
        val signer = SignerInfo.getInstance(signedData.signerInfos.getObjectAt(0))
        val mutatedData = SignedData(
            signedData.digestAlgorithms,
            signedData.encapContentInfo,
            signedData.certificates,
            signedData.crLs,
            DERSet(transform(signer)),
        )
        return ContentInfo(CMSObjectIdentifiers.signedData, mutatedData).getEncoded(ASN1Encoding.DER)
    }

    private fun createTsa(curve: String?, signatureAlgorithm: String): TsaFixture {
        val keyPair = if (curve == null) {
            KeyPairGenerator.getInstance("RSA", provider).apply { initialize(2048) }.generateKeyPair()
        } else {
            KeyPairGenerator.getInstance("EC", provider).apply {
                initialize(ECGenParameterSpec(curve))
            }.generateKeyPair()
        }
        val name = X500Name("CN=Synthetic TSA ${curve ?: "RSA"}")
        val cert = JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            Date(0),
            Date(4_102_444_800_000L),
            name,
            keyPair.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder(signatureAlgorithm).setProvider(provider).build(keyPair.private))
        return TsaFixture(keyPair, cert, signatureAlgorithm)
    }


    private fun generateToken(
        tsa: TsaFixture,
        revision: ByteArray,
        hashOid: ASN1ObjectIdentifier,
        certs: List<X509CertificateHolder> = listOf(tsa.cert),
    ): ByteArray {
        val digestName = when (hashOid) {
            NISTObjectIdentifiers.id_sha256 -> "SHA-256"
            NISTObjectIdentifiers.id_sha384 -> "SHA-384"
            NISTObjectIdentifiers.id_sha512 -> "SHA-512"
            else -> error("Unsupported hash OID: $hashOid")
        }
        val digestProvider = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
        val signerInfoGen = JcaSignerInfoGeneratorBuilder(digestProvider).build(
            JcaContentSignerBuilder(tsa.signatureAlgorithm).setProvider(provider).build(tsa.keyPair.private),
            tsa.cert,
        )
        val tokenGen = TimeStampTokenGenerator(
            signerInfoGen,
            digestProvider.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier("1.2.3.4"),
        ).apply {
            if (certs.isNotEmpty()) addCertificates(CollectionStore(certs))
        }
        val req = TimeStampRequestGenerator().apply { setCertReq(true) }.generate(
            hashOid,
            MessageDigest.getInstance(digestName, provider).digest(revision),
        )
        return tokenGen.generate(req, BigInteger.ONE, Date(1_767_225_600_000L)).encoded
    }

    private fun signEncapsulated(
        tsa: TsaFixture,
        contentType: ASN1ObjectIdentifier,
        content: ByteArray,
    ): ByteArray {
        val digestProvider = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
        val certHash = MessageDigest.getInstance("SHA-256", provider).digest(tsa.cert.encoded)
        val attrs = ASN1EncodableVector().apply {
            add(
                Attribute(
                    PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                    DERSet(SigningCertificateV2(ESSCertIDv2(certHash))),
                ),
            )
        }
        val signerInfoGen = JcaSignerInfoGeneratorBuilder(digestProvider)
            .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(AttributeTable(attrs)))
            .build(
                JcaContentSignerBuilder(tsa.signatureAlgorithm).setProvider(provider).build(tsa.keyPair.private),
                tsa.cert,
            )
        val cmsGen = CMSSignedDataGenerator().apply {
            addSignerInfoGenerator(signerInfoGen)
            addCertificates(CollectionStore(listOf(tsa.cert)))
        }
        return cmsGen.generate(CMSProcessableByteArray(contentType, content), true).encoded
    }
}
