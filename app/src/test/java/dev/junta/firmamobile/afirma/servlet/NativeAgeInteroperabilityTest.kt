package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import dev.junta.firmamobile.verification.OfflineCmsSignaturePolicy
import java.util.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.cms.CMSSignedData
import org.junit.Assert.*
import org.junit.Test

class NativeAgeInteroperabilityTest {
    private fun take(result: LocalSignatureResult): ByteArray {
        assertTrue(result.toString(), result is LocalSignatureResult.Success)
        return (result as LocalSignatureResult.Success).signature.use { it.withBytes(ByteArray::copyOf) }
    }

    private val age = mapOf("expPolicy" to "FirmaAGE")
    private val algorithms = SigningAlgorithm.entries.filter { it != SigningAlgorithm.SHA1_WITH_RSA }

    @Test fun ageCadesRoundTripsForAllStrongSigningDigestsAndSeededPayloads() {
        val key = nonExportableSyntheticIdentity()
        val engine = NativeCadesEngine(clock = generalClockFor(key.identity))
        val policy = checkNotNull(NativeCadesPolicy.parse(checkNotNull(
            NativeSignaturePolicyExpansion.policyProperties(age, NativeSignaturePolicyExpansion.Format.CADES))))
        val random = Random(4705L)
        for (algorithm in algorithms) for (detached in listOf(false, true)) {
            val payload = ByteArray(1 + random.nextInt(8192)).also(random::nextBytes)
            val cms = take(engine.signWithPolicy(payload, key.identity, algorithm, detached, policy))
            assertArrayEquals(cms, ASN1Primitive.fromByteArray(cms).getEncoded(ASN1Encoding.DER))
            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, payload.takeIf { detached }).status)
            assertTrue(NativeCadesPolicy.matches(CMSSignedData(cms).signerInfos.signers.single().signedAttributes, policy))
        }
    }

    @Test fun agePdfNormalizesSubFilterAndEmbedsCanonicalDer() {
        val key = nonExportableSyntheticIdentity()
        val engine = NativePadesEngine(clock = generalClockFor(key.identity))
        val pdf = nativePadesFixture()
        for (algorithm in algorithms) for (filter in listOf("ETSI.CAdES.detached", "adbe.pkcs7.detached")) {
            val options = checkNotNull(NativePadesOptions.parseWithPolicy(age + ("signatureSubFilter" to filter)))
            val signed = take(engine.sign(pdf, key.identity, algorithm, options))
            PDDocument.load(signed).use { doc ->
                val signature = doc.signatureDictionaries.single()
                assertEquals("ETSI.CAdES.detached", signature.subFilter)
                val padded = signature.contents
                val cms = padded.copyOf(checkNotNull(NativeCmsBounds.paddedRootLength(padded, padded.size)))
                assertArrayEquals(cms, ASN1Primitive.fromByteArray(cms).getEncoded(ASN1Encoding.DER))
                assertTrue(NativeCadesPolicy.matches(CMSSignedData(cms).signerInfos.signers.single().signedAttributes, options.policy))
                assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, signature.getSignedContent(signed)).status)
            }
            assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(signed).status)
        }
    }

    @Test fun ageXadesDefaultAndUnsupportedPackagesNormalizeToDetached() {
        for (format in listOf("XAdES", "XAdES Enveloping", "XAdES Externally Detached")) {
            assertEquals(NativeXadesPackaging.DETACHED, NativeXadesOptions.parse(format, age)?.packaging)
        }
        assertEquals(NativeXadesPackaging.ENVELOPED, NativeXadesOptions.parse("XAdES Enveloped", age)?.packaging)
    }

    @Test fun ageCadesSupportsExactEightMiBDocumentAndRejectsOneExtraByte() {
        val key = nonExportableSyntheticIdentity()
        val engine = NativeCadesEngine(clock = generalClockFor(key.identity))
        val policy = checkNotNull(NativeCadesPolicy.parse(checkNotNull(
            NativeSignaturePolicyExpansion.policyProperties(age, NativeSignaturePolicyExpansion.Format.CADES))))
        val payload = ByteArray(NativeAfirmaLimits.DOCUMENT_BYTES)
        Random(4708L).nextBytes(payload)
        for (detached in listOf(false, true)) {
            val cms = take(engine.signWithPolicy(payload, key.identity, SigningAlgorithm.SHA256_WITH_RSA, detached, policy))
            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(cms, payload.takeIf { detached }).status)
            if (detached) assertEquals(OfflineCmsStatus.LIMIT_EXCEEDED, OfflineCmsVerifier.verify(cms, payload + 0.toByte()).status)
        }
    }

    @Test fun ageXadesBindsPolicyIntoSignedPropertiesAndRejectsTampering() {
        val key = nonExportableSyntheticIdentity()
        val engine = NativeXadesEngine(generalClockFor(key.identity))
        for (packaging in listOf("XAdES Detached", "XAdES Enveloped")) for (algorithm in algorithms) {
            val payload = "<document>fixture</document>".toByteArray()
            val options = checkNotNull(NativeXadesOptions.parse(packaging, age))
            val xml = take(engine.sign(payload, key.identity, algorithm, options))
            val doc = NativeSigningXml.parse(xml)
            val identifier = doc.getElementsByTagNameNS(NativeSigningXml.XADES, "Identifier").item(0)
            assertEquals("urn:oid:2.16.724.1.3.1.1.2.1.9", identifier.textContent)
            val policyHash = doc.getElementsByTagNameNS(NativeSigningXml.XADES, "SigPolicyHash").item(0) as org.w3c.dom.Element
            assertEquals("G7roucf600+f03r/o0bAOQ6WAs0=", policyHash.getElementsByTagNameNS(NativeSigningXml.DS, "DigestValue").item(0).textContent)
            assertEquals("http://www.w3.org/2000/09/xmldsig#sha1",
                (policyHash.getElementsByTagNameNS(NativeSigningXml.DS, "DigestMethod").item(0) as org.w3c.dom.Element).getAttribute("Algorithm"))
            val elements = doc.getElementsByTagName("*")
            for (i in 0 until elements.length) (elements.item(i) as org.w3c.dom.Element).let {
                if (it.hasAttribute("Id")) it.setIdAttribute("Id", true)
            }
            val factory = javax.xml.crypto.dsig.XMLSignatureFactory.getInstance("DOM")
            val ctx = javax.xml.crypto.dsig.dom.DOMValidateContext(key.identity.certificate.publicKey,
                doc.getElementsByTagNameNS(NativeSigningXml.DS, "Signature").item(0))
            ctx.setProperty("org.jcp.xml.dsig.secureValidation", false)
            assertTrue(factory.unmarshalXMLSignature(ctx).validate(ctx))
            assertTrue(engine.verify(xml, payload, key.identity.certificate, algorithm, options))
            assertFalse(engine.verify(xml, payload, key.identity.certificate, algorithm, options.copy(policy = null)))
            identifier.textContent = "urn:oid:1.2.3"
            assertFalse(engine.verify(NativeSigningXml.serialize(doc), payload, key.identity.certificate, algorithm, options))
        }
    }

    @Test fun policyDigestLengthIsValidatedForSeededMalformedStructures() {
        val policy = checkNotNull(NativeCadesPolicy.parse(checkNotNull(
            NativeSignaturePolicyExpansion.policyProperties(age, NativeSignaturePolicyExpansion.Format.CADES))))
        val fields = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(policy.encoded()))
        val hash = ASN1Sequence.getInstance(fields.getObjectAt(1))
        OfflineCmsSignaturePolicy.validate(fields)
        val random = Random(4704L)
        repeat(30) {
            val size = random.nextInt(64)
            if (size != 20) {
                val wrong = DERSequence(arrayOf(fields.getObjectAt(0),
                    DERSequence(arrayOf(hash.getObjectAt(0), DEROctetString(ByteArray(size))))))
                assertTrue(runCatching { OfflineCmsSignaturePolicy.validate(wrong) }.isFailure)
            }
        }
    }
}
