package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.JcaLocalSignatureEngine
import dev.junta.firmamobile.signing.LocalSignatureError
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.acceptsPrivateKey
import dev.junta.firmamobile.signing.jcaName
import dev.junta.firmamobile.signing.syntheticEcIdentity
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.net.URLEncoder
import java.security.Signature
import java.util.Base64
import javax.xml.crypto.dsig.XMLSignatureFactory
import javax.xml.crypto.dsig.dom.DOMValidateContext
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cms.CMSSignedData
import java.math.BigInteger
import java.io.ByteArrayInputStream
import dev.junta.firmamobile.signing.SoftwareEcCurvePolicy
import dev.junta.firmamobile.signing.ecAlgorithm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class NativeEcdsaCompatibilityTest {
    private val algorithms = listOf(
        SigningAlgorithm.SHA256_WITH_ECDSA,
        SigningAlgorithm.SHA384_WITH_ECDSA,
        SigningAlgorithm.SHA512_WITH_ECDSA,
    )
    private val curves = listOf("secp256r1", "secp384r1", "secp521r1")
    private val identities by lazy { curves.map(::syntheticEcIdentity) }

    @Test
    fun seededParserAdmitsOnlyKnownAlgorithms() {
        val random = Random(SEED)
        val accepted = SigningAlgorithm.entries.associateBy { it.jcaName().lowercase() }
        val invalid = listOf("SHA1withECDSA", "SHA224withECDSA", "NONEwithECDSA", "SHA3-256withECDSA")
        repeat(PARSER_CASES) {
            val value = if (random.nextBoolean()) accepted.keys.random(random) else invalid.random(random)
            val variant = value.map { if (random.nextBoolean()) it.uppercaseChar() else it.lowercaseChar() }.joinToString("")
            val fields = generalFields(byteArrayOf(1), "CAdES") + ("algorithm" to variant)
            val query = fields.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
            val result = AfirmaServletInvocationParser.parse("afirma://sign?$query", "https://portal.example/start")
            val expected = accepted[variant.lowercase()]
            if (expected == null) {
                assertFalse(result is AfirmaServletParseResult.Accepted)
                assertTrue(runCatching { NativeBatchDescriptor.algorithm(variant) }.isFailure)
            } else {
                assertTrue(result is AfirmaServletParseResult.Accepted)
                (result as AfirmaServletParseResult.Accepted).invocation.use { assertEquals(expected, it.algorithm) }
                assertEquals(expected, NativeBatchDescriptor.algorithm(variant))
            }
        }
    }

    @Test
    fun seededKeyTypeAndCurveMatrixAndRawDer() {
        val random = Random(SEED + 1)
        val keys = identities + listOf(freshSyntheticIdentity(), syntheticEcIdentity("secp256k1"), syntheticEcIdentity("secp224r1"))
        val engine = JcaLocalSignatureEngine()
        repeat(MATRIX_CASES) {
            val index = random.nextInt(keys.size)
            val identity = keys[index]
            val algorithm = SigningAlgorithm.entries.random(random)
            val expected = if (index < curves.size) algorithm == algorithms[index]
                else index == curves.size && algorithm.name.endsWith("_RSA")
            assertEquals(expected, algorithm.acceptsCertificate(identity.certificate))
            identity.withPrivateKey { assertEquals(expected, algorithm.acceptsPrivateKey(it)) }
            val payload = random.nextBytes(random.nextInt(1, MAX_RANDOM_BYTES))
            val result = engine.sign(payload, identity, algorithm)
            if (!expected) assertEquals(LocalSignatureError.UNSUPPORTED_KEY, (result as LocalSignatureResult.Failure).error)
            else (result as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { der ->
                    if (index < curves.size) {
                        val asn1 = ASN1Sequence.getInstance(der)
                        assertEquals(2, asn1.size())
                        assertArrayEquals(der, asn1.getEncoded("DER"))
                        val xml = NativeXmlEcdsaEncoding.toXml(der, algorithm)
                        assertEquals(listOf(64, 96, 132)[index], xml.size)
                        assertArrayEquals(der, NativeXmlEcdsaEncoding.toDer(xml, algorithm))
                    }
                    assertTrue(Signature.getInstance(algorithm.jcaName()).run {
                        initVerify(identity.certificate.publicKey)
                        update(payload)
                        verify(der)
                    })
                }
            }
        }
    }

    @Test
    fun seededRoundTripsAcrossAllFormatsAndCurves() {
        val random = Random(SEED + 2)
        for ((index, algorithm) in algorithms.withIndex()) {
            val identity = identities[index]
            val clock = generalClockFor(identity)
            repeat(FORMAT_CASES_PER_CURVE) {
                val input = random.nextBytes(random.nextInt(1, MAX_RANDOM_BYTES))
                checkCades(identity, algorithm, clock, input, random.nextBoolean())
                checkPades(identity, algorithm, clock, input)
                checkXades(identity, algorithm, clock, input)
            }
        }
    }

    @Test
    fun mismatchAndUnknownCurveAreTypedRejectionsBeforeSigning() {
        val rsa = freshSyntheticIdentity()
        val p256 = identities.first()
        val weak = syntheticEcIdentity("secp256k1")
        val cases = listOf(
            rsa to algorithms.first(),
            p256 to SigningAlgorithm.SHA256_WITH_RSA,
            p256 to algorithms.last(),
            weak to algorithms.first(),
        )
        for ((identity, algorithm) in cases) {
            val clock = generalClockFor(identity)
            val payload = byteArrayOf(1)
            val options = NativeXadesOptions(NativeXadesPackaging.ENVELOPING, "application/octet-stream", null)
            val results = listOf(
                JcaLocalSignatureEngine().sign(payload, identity, algorithm),
                NativeCadesEngine(clock = clock).sign(payload, identity, algorithm, true),
                NativePadesEngine(clock = clock).sign(nativePadesFixture(), identity, algorithm),
                NativeXadesEngine(clock).sign(payload, identity, algorithm, options),
            )
            for (result in results) {
                assertEquals(LocalSignatureError.UNSUPPORTED_KEY, (result as LocalSignatureResult.Failure).error)
            }
        }
    }

    @Test
    fun exhaustiveWireDigestAndCertificateMatrix() = runBlocking<Unit> {
        val rsa = freshSyntheticIdentity()
        val unsupported = listOf(syntheticEcIdentity("secp224r1"), syntheticEcIdentity("secp256k1"))
        val keys = identities + rsa + unsupported
        val input = byteArrayOf(1, 2, 3)
        for ((keyIndex, identity) in keys.withIndex()) {
            for ((digestIndex, digest) in listOf("SHA256", "SHA384", "SHA512").withIndex()) {
                for (wire in listOf(digest, digest + "withRSA", digest + "withECDSA")) {
                    val expected = when {
                        keyIndex == digestIndex -> algorithms[digestIndex]
                        keyIndex == identities.size && !wire.endsWith("ECDSA") ->
                            SigningAlgorithm.valueOf(digest + "_WITH_RSA")
                        else -> null
                    }
                    val invocation = acceptedGeneral("sign", generalFields(input, "CAdES") + ("algorithm" to wire))
                    var stored: String? = null
                    var approved = 0
                    NativeAfirmaOperation(invocation, AfirmaResultTransport { _, _, result ->
                        stored = result
                        AfirmaDeliveryResult.ACKNOWLEDGED
                    }, generalClockFor(identity)).use { op ->
                        assertEquals(expected, invocation.resolveAlgorithm(identity.certificate))
                        assertEquals(expected != null, op.certificateCompatible(identity))
                        if (expected != null) {
                            assertEquals(expected.jcaName(), op.detailsForIdentity(identity).algorithm)
                            assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, op.execute(identity) { approved++ })
                            val cms = AfirmaIntermediateCipher.decode(checkNotNull(stored).substringAfter('|'), null)
                            assertTrue(NativeCadesEngine(clock = generalClockFor(identity)).verify(
                                cms, input, identity.certificate, expected, true))
                            assertEquals(1, approved)
                        } else {
                            assertTrue(runCatching { op.execute(identity) { approved++ } }.isFailure)
                            assertNull(stored)
                            assertEquals(0, approved)
                        }
                    }
                }
            }
            for (algorithm in SigningAlgorithm.entries) {
                val expected = if (keyIndex < identities.size) algorithm == algorithms[keyIndex]
                    else keyIndex == identities.size && algorithm.name.endsWith("_RSA")
                assertEquals(expected, algorithm.acceptsCertificate(identity.certificate))
                identity.withPrivateKey { assertEquals(expected, algorithm.acceptsPrivateKey(it)) }
            }
        }
    }

    @Test
    fun deterministicDerAndP1363Boundaries() {
        for (algorithm in algorithms) {
            val order = SoftwareEcCurvePolicy.parameters(checkNotNull(algorithm.ecAlgorithm())).order
            val width = (order.bitLength() + 7) / 8
            val one = BigInteger.ONE
            val invalid = listOf(
                der(BigInteger.ZERO, one), der(one, BigInteger.ZERO),
                der(order, one), der(one, order), der(one.negate(), one), der(one, one.negate()),
                der(one), der(one, one, one),
                byteArrayOf(0x30, 7, 2, 2, 0, 1, 2, 1, 1),
            )
            for (vector in invalid) {
                assertTrue(runCatching { NativeXmlEcdsaEncoding.toXml(vector, algorithm) }.isFailure)
            }
            val valid = der(BigInteger.valueOf(128), one)
            val xml = NativeXmlEcdsaEncoding.toXml(valid, algorithm)
            assertEquals(2 * width, xml.size)
            assertTrue(xml.copyOfRange(0, width - 1).all { it == 0.toByte() })
            assertEquals(0x80.toByte(), xml[width - 1])
            assertTrue(xml.copyOfRange(width, xml.lastIndex).all { it == 0.toByte() })
            assertEquals(1.toByte(), xml.last())
            assertArrayEquals(valid, NativeXmlEcdsaEncoding.toDer(xml, algorithm))
            val high = der(order - one, order - one)
            assertArrayEquals(high, NativeXmlEcdsaEncoding.toDer(NativeXmlEcdsaEncoding.toXml(high, algorithm), algorithm))
            for (length in listOf(0, 1, width, 2 * width - 1, 2 * width + 1, 4 * width)) {
                assertTrue(runCatching { NativeXmlEcdsaEncoding.toDer(ByteArray(length) { 1 }, algorithm) }.isFailure)
            }
            val orderBytes = order.toByteArray().takeLast(width).toByteArray()
            for (index in 0..1) {
                val zero = xml.copyOf().apply { fill(0, index * width, (index + 1) * width) }
                val outOfRange = xml.copyOf().apply { orderBytes.copyInto(this, index * width) }
                assertTrue(runCatching { NativeXmlEcdsaEncoding.toDer(zero, algorithm) }.isFailure)
                assertTrue(runCatching { NativeXmlEcdsaEncoding.toDer(outOfRange, algorithm) }.isFailure)
            }
        }
    }

    private fun der(vararg integers: BigInteger): ByteArray =
        DERSequence(integers.map(::ASN1Integer).toTypedArray()).getEncoded("DER")

    @Test
    fun cmsSignatureAlgorithmRequiresAbsentRfc5758Parameters() {
        val expectedOids = listOf("1.2.840.10045.4.3.2", "1.2.840.10045.4.3.3", "1.2.840.10045.4.3.4")
        for ((index, algorithm) in algorithms.withIndex()) {
            val identity = identities[index]
            val clock = generalClockFor(identity)
            val original = byteArrayOf(1, 2, 3)
            val cades = NativeCadesEngine(clock = clock)
            val signature = cades.sign(original, identity, algorithm, true) as LocalSignatureResult.Success
            signature.signature.use { it.withBytes { cms ->
                val mutated = cmsWithNullParameters(cms, expectedOids[index])
                assertFalse(cades.verify(mutated, original, identity.certificate, algorithm, true))
                assertNotEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(mutated, original).status)
            } }
            val originalPdf = nativePadesFixture()
            val pades = NativePadesEngine(clock = clock)
            val signedPdf = pades.sign(originalPdf, identity, algorithm) as LocalSignatureResult.Success
            signedPdf.signature.use { it.withBytes { pdf ->
                val mutated = com.tom_roush.pdfbox.pdmodel.PDDocument.load(pdf).use { doc ->
                    val dict = doc.signatureDictionaries.single()
                    val range = dict.byteRange
                    val rawCms = dict.contents
                    val bytes = ByteArrayInputStream(rawCms)
                    ASN1InputStream(bytes).use { parser -> assertNotNull(parser.readObject()) }
                    val cms = rawCms.copyOf(rawCms.size - bytes.available())
                    val tampered = cmsWithNullParameters(cms, expectedOids[index])
                    val hex = tampered.joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
                    val capacity = range[2] - range[1] - 2
                    assertTrue(hex.length <= capacity)
                    pdf.copyOf().also { result ->
                        hex.padEnd(capacity, '0').toByteArray(Charsets.US_ASCII).copyInto(result, range[1] + 1)
                        assertArrayEquals(NativePdfByteRange.extract(pdf, range, originalPdf),
                            NativePdfByteRange.extract(result, range, originalPdf))
                    }
                }
                assertFalse(pades.verify(mutated, originalPdf, identity.certificate, algorithm))
                assertNotEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(mutated).status)
            } }
        }
    }

    private fun cmsWithNullParameters(cms: ByteArray, expectedOid: String): ByteArray {
        val info = ContentInfo.getInstance(ASN1Sequence.getInstance(cms))
        val data = SignedData.getInstance(info.content)
        val old = SignerInfo.getInstance(data.signerInfos.getObjectAt(0))
        assertEquals(expectedOid, old.digestEncryptionAlgorithm.algorithm.id)
        assertNull(old.digestEncryptionAlgorithm.parameters)
        val changed = SignerInfo(old.sid, old.digestAlgorithm, old.authenticatedAttributes,
            AlgorithmIdentifier(old.digestEncryptionAlgorithm.algorithm, DERNull.INSTANCE),
            old.encryptedDigest, old.unauthenticatedAttributes)
        val replacement = SignedData(data.digestAlgorithms, data.encapContentInfo, data.certificates,
            data.getCRLs(), DERSet(changed))
        val result = ContentInfo(info.contentType, replacement).getEncoded("DER")
        assertArrayEquals(CMSSignedData(cms).signerInfos.signers.single().signature,
            CMSSignedData(result).signerInfos.signers.single().signature)
        return result
    }

    private fun checkCades(identity: UnlockedIdentity, algorithm: SigningAlgorithm, clock: java.time.Clock,
        input: ByteArray, detached: Boolean) {
        val engine = NativeCadesEngine(clock = clock)
        val signed = engine.sign(input, identity, algorithm, detached) as LocalSignatureResult.Success
        signed.signature.use { it.withBytes { cms ->
            assertTrue(engine.verify(cms, input, identity.certificate, algorithm, detached))
            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, if (detached) input else null).status)
        } }
    }

    private fun checkPades(identity: UnlockedIdentity, algorithm: SigningAlgorithm, clock: java.time.Clock, input: ByteArray) {
        val original = java.io.ByteArrayOutputStream().use { out ->
            com.tom_roush.pdfbox.pdmodel.PDDocument().use { pdf ->
                pdf.addPage(com.tom_roush.pdfbox.pdmodel.PDPage())
                pdf.documentInformation.title = Base64.getEncoder().encodeToString(input)
                pdf.save(out)
            }
            out.toByteArray()
        }
        val engine = NativePadesEngine(clock = clock)
        val signed = engine.sign(original, identity, algorithm) as LocalSignatureResult.Success
        signed.signature.use { it.withBytes { pdf ->
            assertTrue(engine.verify(pdf, original, identity.certificate, algorithm))
            assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(pdf).status)
        } }
    }

    private fun checkXades(identity: UnlockedIdentity, algorithm: SigningAlgorithm, clock: java.time.Clock, input: ByteArray) {
        val engine = NativeXadesEngine(clock)
        val options = NativeXadesOptions(NativeXadesPackaging.ENVELOPING, "application/octet-stream", null)
        val signed = engine.sign(input, identity, algorithm, options) as LocalSignatureResult.Success
        signed.signature.use { it.withBytes { xml ->
            assertTrue(engine.verify(xml, input, identity.certificate, algorithm, options))
            val doc = NativeSigningXml.parse(xml)
            val nodes = doc.getElementsByTagName("*")
            for (index in 0 until nodes.length) (nodes.item(index) as Element).let {
                if (it.hasAttribute("Id")) it.setIdAttribute("Id", true)
            }
            val context = DOMValidateContext(identity.certificate.publicKey,
                doc.getElementsByTagNameNS(NativeSigningXml.DS, "Signature").item(0))
            context.setProperty("org.jcp.xml.dsig.secureValidation", false)
            assertTrue(XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(context).validate(context))
        } }
    }

    companion object {
        private const val SEED = 20261207
        private const val PARSER_CASES = 300
        private const val MATRIX_CASES = 300
        private const val FORMAT_CASES_PER_CURVE = 4
        private const val MAX_RANDOM_BYTES = 192
    }
}
