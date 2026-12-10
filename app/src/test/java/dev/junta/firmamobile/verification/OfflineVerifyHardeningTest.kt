package dev.junta.firmamobile.verification

import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.isValidRsaPublicKey
import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigSyntheticFixtures
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationPresentation
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationState
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationWorker
import dev.junta.firmamobile.ui.offlineverification.SyntheticOfflineDocument
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import kotlinx.coroutines.test.runTest
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.SimpleAttributeTableGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineVerifyHardeningTest {
    @Test
    fun shadowAttackModifyingPageOrInfoUnderDocTimestampIsRejected() {
        val signed = OfflinePadesVerifierTest.signedPdf()
        val shadowInfo = OfflinePadesVerifierTest.appendRevision(
            signed,
            listOf(9 to "<< /Title (Shadow Attack) >>"),
            "/Info 9 0 R",
            10,
        )
        val stampedShadowInfo = appendDocTimestamp(shadowInfo)
        val infoResult = OfflinePadesVerifier.verify(stampedShadowInfo)
        assertEquals(OfflineCmsStatus.INVALID, infoResult.status)
        assertTrue(infoResult.document!!.unsignedChanges)
        assertFalse(infoResult.document.verifiedTrailingTimestampCoverage)
        val presentation = OfflineVerificationPresentation.from(
            OfflineVerificationState(
                outcome = OfflineVerificationOutcome.INVALID,
                verifiedSigners = infoResult.verifiedSigners,
                document = infoResult.document,
            ),
        )!!
        assertFalse(presentation.positive)
        assertTrue(presentation.showUnsignedChanges)

        val shadowPage = OfflinePadesVerifierTest.appendRevision(
            signed,
            listOf(3 to "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >>"),
            "",
            9,
        )
        val stampedShadowPage = appendDocTimestamp(shadowPage)
        val pageResult = OfflinePadesVerifier.verify(stampedShadowPage)
        assertEquals(OfflineCmsStatus.INVALID, pageResult.status)
        assertTrue(pageResult.document!!.unsignedChanges)
        assertFalse(pageResult.document.verifiedTrailingTimestampCoverage)
    }

    @Test
    fun sha1TsaSignatureAndSha1ImprintAreRejected() {
        assertNull(NativePdfSignerAlgorithms.fromOids("1.3.14.3.2.26", "1.2.840.113549.1.1.5"))
        assertNull(NativePdfSignerAlgorithms.fromOids("1.3.14.3.2.26", "1.2.840.113549.1.1.1"))
        val signed = OfflinePadesVerifierTest.signedPdf()
        val sha1Tsa = appendDocTimestamp(signed, algorithm = "SHA1withRSA")
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(sha1Tsa).status)

        val sha1Imprint = appendDocTimestamp(signed, imprintOid = OIWObjectIdentifiers.idSHA1)
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(sha1Imprint).status)
    }

    @Test
    fun workerRecoversCleanlyFromOutOfMemoryError() = runTest {
        val completion = OfflineVerificationWorker.verify(
            SyntheticOfflineDocument(byteArrayOf(1, 2, 3)),
            null,
        ) { _, _ ->
            throw OutOfMemoryError("simulated OOM")
        }
        assertEquals(OfflineVerificationOutcome.LIMIT_EXCEEDED, completion.outcome)
    }

    @Test
    fun rsaMinimumKeySizeAndOddExponentPolicyAreEnforced() {
        val weakKey = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val weakCert = selfSignedCert(weakKey)
        assertFalse(SigningAlgorithm.SHA256_WITH_RSA.acceptsCertificate(weakCert))
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAlgorithmPolicy.validatePublicKey(
                NISTObjectIdentifiers.id_sha256.id,
                PKCSObjectIdentifiers.sha256WithRSAEncryption.id,
                weakKey.public,
            )
        }

        val strongKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val strongPub = strongKey.public as RSAPublicKey
        val evenExponentKey = object : RSAPublicKey by strongPub {
            override fun getPublicExponent(): BigInteger = BigInteger.valueOf(2)
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAlgorithmPolicy.validatePublicKey(
                NISTObjectIdentifiers.id_sha256.id,
                PKCSObjectIdentifiers.sha256WithRSAEncryption.id,
                evenExponentKey,
            )
        }
    }

    @Test
    fun caAndEncryptionOnlyCertificatesAreRejectedAcrossEngines() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val caCert = selfSignedCert(key, isCa = true, keyUsage = KeyUsage.keyCertSign)
        val encOnlyCert = selfSignedCert(key, isCa = false, keyUsage = KeyUsage.keyEncipherment)
        val validSignCert = selfSignedCert(key, isCa = false, keyUsage = KeyUsage.digitalSignature)

        val caMaterial = OfflineCmsSignerMaterial(key, caCert, "SHA256withRSA")
        val encMaterial = OfflineCmsSignerMaterial(key, encOnlyCert, "SHA256withRSA")
        val validMaterial = OfflineCmsSignerMaterial(key, validSignCert, "SHA256withRSA")
        val caCms = OfflineCmsFixtures.signed(byteArrayOf(1), listOf(caMaterial))
        val encCms = OfflineCmsFixtures.signed(byteArrayOf(1), listOf(encMaterial))
        val validCms = OfflineCmsFixtures.signed(byteArrayOf(1), listOf(validMaterial))
        assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(caCms).status)
        assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(encCms).status)
        assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(validCms).status)

        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(signedPdfWithCert(key, caCert)).status)
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(signedPdfWithCert(key, encOnlyCert)).status)
        val validPdf = signedPdfWithCert(key, validSignCert)
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(validPdf).status)
    }

    @Test
    fun padesEtsiCadesDetachedRequiresSigningCertificateAttribute() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = selfSignedCert(key, keyUsage = KeyUsage.digitalSignature)
        val withoutBinding = signedPdfWithCert(key, cert, subFilter = "ETSI.CAdES.detached", includeCertBinding = false)
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(withoutBinding).status)

        val withBinding = signedPdfWithCert(key, cert, subFilter = "ETSI.CAdES.detached", includeCertBinding = true)
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(withBinding).status)
    }

    @Test
    fun expiredSignerAtDocTimestampGenTimeIsRejected() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val expiredCert = selfSignedCert(
            key,
            notBefore = Date(0L),
            notAfter = Date(1_000_000_000_000L),
        )
        val signed = signedPdfWithCert(key, expiredCert)
        val stampedAfterExpiry = appendDocTimestamp(signed, genTime = Date(1_767_225_600_000L))
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(stampedAfterExpiry).status)
    }

    @Test
    fun archiveDocTimestampRenewalAfterSignerExpiryRemainsValid() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = selfSignedCert(
            key,
            notBefore = Date(0L),
            notAfter = Date(1_000_000_000_000L),
        )
        val signed = signedPdfWithCert(key, cert)
        val initialStamp = appendDocTimestamp(signed, genTime = Date(900_000_000_000L))
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(initialStamp).status)

        val renewedAfterExpiry = appendDocTimestamp(
            previous = initialStamp,
            genTime = Date(1_767_225_600_000L),
            sigObjNum = 9,
            widgetObjNum = 10,
            dssObjNum = 11,
            fieldsList = "5 0 R 7 0 R 10 0 R",
        )
        val result = OfflinePadesVerifier.verify(renewedAfterExpiry)
        assertEquals(OfflineCmsStatus.VERIFIED, result.status)
        assertTrue(result.document?.verifiedTrailingTimestampCoverage == true)
    }

    @Test
    fun xadesSha1SignatureIsRejected() {
        val fixture = XsigSyntheticFixtures.sign(
            packaging = NativeXadesPackaging.ENVELOPING,
            payload = "payload".toByteArray(),
            algorithm = SigningAlgorithm.SHA1_WITH_RSA,
        )
        assertEquals(XsigCryptographicStatus.UNSUPPORTED, XsigVerifier.verify(fixture.bytes, null).cryptographicStatus)
    }

    @Test
    fun nonMonotonicDocTimestampGenTimeIsRejected() {
        val signed = OfflinePadesVerifierTest.signedPdf()
        val firstStamp = appendDocTimestamp(signed, genTime = Date(1_767_225_600_000L))
        val secondLaterStamp = appendDocTimestamp(
            previous = firstStamp,
            genTime = Date(1_767_225_700_000L),
            sigObjNum = 9,
            widgetObjNum = 10,
            dssObjNum = 11,
            fieldsList = "5 0 R 7 0 R 10 0 R",
        )
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(secondLaterStamp).status)

        val secondEarlierStamp = appendDocTimestamp(
            previous = firstStamp,
            genTime = Date(1_767_225_500_000L),
            sigObjNum = 9,
            widgetObjNum = 10,
            dssObjNum = 11,
            fieldsList = "5 0 R 7 0 R 10 0 R",
        )
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(secondEarlierStamp).status)
    }

    @Test
    fun rsaKeyPolicyEnforcesExactBitBoundsAndValid2048Path() {
        fun stubRsa(bits: Int, exp: BigInteger): RSAPublicKey = object : RSAPublicKey {
            override fun getModulus(): BigInteger = BigInteger.ONE.shiftLeft(bits - 1)
            override fun getPublicExponent(): BigInteger = exp
            override fun getAlgorithm(): String = "RSA"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        assertFalse(isValidRsaPublicKey(stubRsa(2047, BigInteger.valueOf(65_537))))
        assertTrue(isValidRsaPublicKey(stubRsa(2048, BigInteger.valueOf(65_537))))
        assertTrue(isValidRsaPublicKey(stubRsa(8192, BigInteger.valueOf(65_537))))
        assertFalse(isValidRsaPublicKey(stubRsa(8193, BigInteger.valueOf(65_537))))
        assertTrue(isValidRsaPublicKey(stubRsa(2048, BigInteger.valueOf(3))))
        assertFalse(isValidRsaPublicKey(stubRsa(2048, BigInteger.valueOf(2))))
        assertFalse(isValidRsaPublicKey(stubRsa(2048, BigInteger.valueOf(4))))

        val key2048 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert2048 = selfSignedCert(key2048, keyUsage = KeyUsage.digitalSignature)
        val cms = OfflineCmsFixtures.signed(
            "ok".toByteArray(),
            listOf(OfflineCmsSignerMaterial(key2048, cert2048, "SHA256withRSA")),
        )
        assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms).status)
        val pdf2048 = signedPdfWithCert(key2048, cert2048)
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(pdf2048).status)
    }

    @Test
    fun padesEtsiCadesDetachedRejectsUnauthenticatedAttributesWhilePkcs7Allows() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = selfSignedCert(key, keyUsage = KeyUsage.digitalSignature)
        val cadesWithUnsigned = signedPdfWithCert(
            key,
            cert,
            subFilter = "ETSI.CAdES.detached",
            includeCertBinding = true,
            includeUnsignedAttr = true,
        )
        assertEquals(OfflineCmsStatus.UNSUPPORTED, OfflinePadesVerifier.verify(cadesWithUnsigned).status)

        val pkcs7WithUnsigned = signedPdfWithCert(
            key,
            cert,
            subFilter = "adbe.pkcs7.detached",
            includeCertBinding = true,
            includeUnsignedAttr = true,
        )
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(pkcs7WithUnsigned).status)
    }

    @Test
    fun docTimestampTrustPolicyRejectsUntrustedTsaWhileAcceptingTrustedAnchor() = runTest {
        val caKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val caCert = selfSignedCert(caKey, isCa = true, keyUsage = KeyUsage.keyCertSign)
        val tsaKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val tsaHolder = JcaX509v3CertificateBuilder(
            X500Name("CN=Hardening Test"),
            BigInteger.TEN,
            Date(0L),
            Date(4_102_444_800_000L),
            X500Name("CN=Test TSA"),
            tsaKey.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(caKey.private))
        val tsaCert = JcaX509CertificateConverter().getCertificate(tsaHolder)
        val otherKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val otherCert = selfSignedCert(otherKey, isCa = true, keyUsage = KeyUsage.keyCertSign)

        val stamped = appendDocTimestamp(
            OfflinePadesVerifierTest.signedPdf(),
            customTsaKey = tsaKey,
            customTsaHolder = tsaHolder,
        )
        assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(stamped).status)

        val untrusted = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = setOf(otherCert))
        assertEquals(OfflineCmsStatus.INVALID, untrusted.status)
        assertFalse(untrusted.document?.verifiedTrailingTimestampCoverage == true)

        val trustedChain = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = setOf(caCert))
        assertEquals(OfflineCmsStatus.VERIFIED, trustedChain.status)
        assertTrue(trustedChain.document?.verifiedTrailingTimestampCoverage == true)

        val trustedLeaf = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = setOf(tsaCert))
        assertEquals(OfflineCmsStatus.VERIFIED, trustedLeaf.status)
        assertTrue(trustedLeaf.document?.verifiedTrailingTimestampCoverage == true)

        val nonCaIssuerCert = selfSignedCert(caKey, isCa = false, keyUsage = KeyUsage.digitalSignature)
        val nonCaAnchor = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = setOf(nonCaIssuerCert))
        assertEquals(OfflineCmsStatus.INVALID, nonCaAnchor.status)
        assertFalse(nonCaAnchor.document?.verifiedTrailingTimestampCoverage == true)

        val workerUntrusted = OfflineVerificationWorker.verify(
            SyntheticOfflineDocument(stamped),
            null,
            trustedTsaCertificates = setOf(otherCert),
        ) { _, _ -> error("PDF must not reach CMS worker") }
        assertEquals(OfflineVerificationOutcome.INVALID, workerUntrusted.outcome)

        val workerTrusted = OfflineVerificationWorker.verify(
            SyntheticOfflineDocument(stamped),
            null,
            trustedTsaCertificates = setOf(caCert),
        ) { _, _ -> error("PDF must not reach CMS worker") }
        assertEquals(OfflineVerificationOutcome.VERIFIED, workerTrusted.outcome)
        assertTrue(workerTrusted.document?.verifiedTrailingTimestampCoverage == true)
    }

    @Test
    fun docTimestampTrustPolicySupportsIntermediateCaChainAndRejectsEmptyTrustSet() {
        val rootKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rootCert = selfSignedCert(
            rootKey,
            isCa = true,
            keyUsage = KeyUsage.keyCertSign,
            subject = "CN=Test Root CA",
        )
        val intermediateKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val intermediateHolder = JcaX509v3CertificateBuilder(
            X500Name("CN=Test Root CA"),
            BigInteger.valueOf(2L),
            Date(0L),
            Date(4_102_444_800_000L),
            X500Name("CN=Test Intermediate CA"),
            intermediateKey.public,
        ).addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(rootKey.private))
        val tsaKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val tsaHolder = JcaX509v3CertificateBuilder(
            X500Name("CN=Test Intermediate CA"),
            BigInteger.TEN,
            Date(0L),
            Date(4_102_444_800_000L),
            X500Name("CN=Chained TSA"),
            tsaKey.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(intermediateKey.private))
        val stamped = appendDocTimestamp(
            OfflinePadesVerifierTest.signedPdf(),
            customTsaKey = tsaKey,
            customTsaHolder = tsaHolder,
            extraTsaCerts = listOf(intermediateHolder),
        )

        val integrityOnly = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = null)
        assertEquals(OfflineCmsStatus.VERIFIED, integrityOnly.status)
        assertTrue(integrityOnly.document?.verifiedTrailingTimestampCoverage == true)

        val trustedViaIntermediate = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = setOf(rootCert))
        assertEquals(OfflineCmsStatus.VERIFIED, trustedViaIntermediate.status)
        assertTrue(trustedViaIntermediate.document?.verifiedTrailingTimestampCoverage == true)

        val emptyTrust = OfflinePadesVerifier.verify(stamped, trustedTsaCertificates = emptySet())
        assertEquals(OfflineCmsStatus.INVALID, emptyTrust.status)
        assertFalse(emptyTrust.document?.verifiedTrailingTimestampCoverage == true)
    }

    private fun selfSignedCert(
        key: KeyPair,
        isCa: Boolean = false,
        keyUsage: Int? = null,
        notBefore: Date = Date(0L),
        notAfter: Date = Date(4_102_444_800_000L),
        subject: String = "CN=Hardening Test",
    ): X509Certificate {
        val name = X500Name(subject)
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            notBefore,
            notAfter,
            name,
            key.public,
        )
        if (isCa) {
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        }
        if (keyUsage != null) {
            builder.addExtension(Extension.keyUsage, true, KeyUsage(keyUsage))
        }
        val holder = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(key.private))
        return JcaX509CertificateConverter().getCertificate(holder)
    }

    private fun signedPdfWithCert(
        key: KeyPair,
        cert: X509Certificate,
        subFilter: String = "adbe.pkcs7.detached",
        includeCertBinding: Boolean = true,
        includeUnsignedAttr: Boolean = false,
    ): ByteArray {
        val placeholder = "0".repeat(16_384)
        val dict = "<< /Type /Sig /Filter /Adobe.PPKLite /SubFilter /$subFilter " +
            "/ByteRange [${"0".repeat(43)}] /Contents <$placeholder> >>"
        val pdf = OfflinePadesVerifierTest.fixture(dict)
        val text = pdf.toString(Charsets.US_ASCII)
        val gap = text.lastIndexOf("<$placeholder>")
        val end = gap + placeholder.length + 2
        "0 $gap $end ${pdf.size - end}".padEnd(43).toByteArray()
            .copyInto(pdf, text.lastIndexOf("/ByteRange [") + 12)
        val holder = X509CertificateHolder(cert.encoded)
        val generator = CMSSignedDataGenerator().apply {
            addCertificates(JcaCertStore(listOf(cert)))
            val builder = JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
            if (includeCertBinding) {
                val hash = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                val binding = Attribute(
                    PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                    DERSet(SigningCertificateV2(ESSCertIDv2(hash))),
                )
                builder.setSignedAttributeGenerator(
                    DefaultSignedAttributeTableGenerator(AttributeTable(binding)),
                )
            }
            if (includeUnsignedAttr) {
                val unsignedAttr = Attribute(
                    ASN1ObjectIdentifier("1.2.3.4.5"),
                    DERSet(ASN1ObjectIdentifier("1.2.3.4.6")),
                )
                builder.setUnsignedAttributeGenerator(
                    SimpleAttributeTableGenerator(AttributeTable(unsignedAttr)),
                )
            }
            addSignerInfoGenerator(
                builder.build(JcaContentSignerBuilder("SHA256withRSA").build(key.private), holder),
            )
        }
        val signedBytes = pdf.copyOfRange(0, gap) + pdf.copyOfRange(end, pdf.size)
        val der = generator.generate(CMSProcessableByteArray(signedBytes), false).encoded
        der.joinToString("") { "%02x".format(it) }.padEnd(placeholder.length, '0')
            .toByteArray().copyInto(pdf, gap + 1)
        return pdf
    }

    private fun appendDocTimestamp(
        previous: ByteArray,
        algorithm: String = "SHA256withRSA",
        imprintOid: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha256,
        genTime: Date = Date(1_767_225_600_000L),
        customTsaKey: KeyPair? = null,
        customTsaHolder: X509CertificateHolder? = null,
        extraTsaCerts: List<X509CertificateHolder> = emptyList(),
        sigObjNum: Int = 6,
        widgetObjNum: Int = 7,
        dssObjNum: Int = 8,
        fieldsList: String = "5 0 R 7 0 R",
    ): ByteArray {
        val placeholder = "0".repeat(16_384)
        val dictionary = "<< /Type /DocTimeStamp /Filter /Adobe.PPKLite /SubFilter /ETSI.RFC3161 " +
            "/ByteRange [${"0".repeat(43)}] /Contents <$placeholder> >>"
        val pdf = OfflinePadesVerifierTest.appendRevision(
            previous,
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R /DSS $dssObjNum 0 R " +
                    "/AcroForm << /Fields [$fieldsList] /SigFlags 3 >> >>",
                sigObjNum to dictionary,
                widgetObjNum to "<< /Type /Annot /Subtype /Widget /FT /Sig /T (Timestamp$widgetObjNum) " +
                    "/V $sigObjNum 0 R /Rect [0 0 0 0] >>",
                dssObjNum to "<< /Certs [] /OCSPs [] /CRLs [] /VRI << >> >>",
            ),
            "",
            dssObjNum + 1,
        )
        val text = pdf.toString(Charsets.US_ASCII)
        val gap = text.lastIndexOf("<$placeholder>")
        val end = gap + placeholder.length + 2
        "0 $gap $end ${pdf.size - end}".padEnd(43).toByteArray()
            .copyInto(pdf, text.lastIndexOf("/ByteRange [") + 12)
        val content = pdf.copyOfRange(0, gap) + pdf.copyOfRange(end, pdf.size)
        val tsaKey = customTsaKey ?: KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Hardening Test")
        val cert = customTsaHolder ?: JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            Date(0L),
            Date(4_102_444_800_000L),
            name,
            tsaKey.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder(algorithm).build(tsaKey.private))
        val digest = JcaDigestCalculatorProviderBuilder().build()
        val signer = JcaSignerInfoGeneratorBuilder(digest)
            .build(JcaContentSignerBuilder(algorithm).build(tsaKey.private), cert)
        val tsaGen = TimeStampTokenGenerator(
            signer,
            digest.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier("1.2.3.4"),
        ).apply { addCertificates(CollectionStore(listOf(cert) + extraTsaCerts)) }
        val hashAlgName = if (imprintOid == OIWObjectIdentifiers.idSHA1) "SHA-1" else "SHA-256"
        val req = TimeStampRequestGenerator().apply { setCertReq(true) }
            .generate(imprintOid, MessageDigest.getInstance(hashAlgName).digest(content))
        val der = tsaGen.generate(req, BigInteger.ONE, genTime).encoded
        der.joinToString("") { "%02x".format(it) }.padEnd(placeholder.length, '0')
            .toByteArray().copyInto(pdf, gap + 1)
        return pdf
    }
}
