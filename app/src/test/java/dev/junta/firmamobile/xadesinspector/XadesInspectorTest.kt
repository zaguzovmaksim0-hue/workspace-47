package dev.junta.firmamobile.xadesinspector

import javax.xml.crypto.dsig.CanonicalizationMethod
import javax.xml.crypto.dsig.DigestMethod
import javax.xml.crypto.dsig.SignatureMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XadesInspectorTest {
    @Test
    fun envelopedSignatureCoversDocumentButNotCertificateTrust() {
        val fixture = SignedXmlFixture()
        fixture.sign()
        val xml = fixture.bytes()
        val original = xml.copyOf()
        val result = XadesInspector.inspect(xml)
        val report = result.signatures.single()
        assertEquals(XmlInspectionState.INSPECTED, result.state)
        assertEquals(XmlCheck.MATCH, report.signatureValue)
        assertEquals(XmlCheck.MATCH, report.signedProperties)
        assertEquals(listOf(XmlCoverage.DOCUMENT, XmlCoverage.SIGNED_PROPERTIES), report.references.map { it.coverage })
        assertTrue(report.signedDataIntact)
        assertTrue(report.coversDocument)
        assertEquals(XadesStructure.BASIC, report.evidence?.structure)
        assertEquals(XadesPolicy.ABSENT, report.evidence?.policy)
        assertEquals(TrustAssessment.NOT_EVALUATED, report.trust)
        assertTrue(original.contentEquals(xml))
    }

    @Test
    fun wrongContentAndWrongSignatureHaveDifferentResults() {
        val xml = SignedXmlFixture()
        val sig = xml.sign()
        val before = xml.data.textContent
        xml.data.textContent = "A different draft"
        val content = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.MATCH, content.signatureValue)
        assertEquals(XmlCheck.MISMATCH, content.references.first().digest)
        assertFalse(content.signedDataIntact)
        xml.data.textContent = before
        sig.first("SignatureValue").textContent = ByteArray(256).b64()
        val signature = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.MISMATCH, signature.signatureValue)
        assertTrue(signature.references.all { it.digest == XmlCheck.MATCH })
        assertFalse(signature.signedDataIntact)
    }

    @Test
    fun commonC14nAndSha2VariantsUseTheDeclaredAlgorithms() {
        val methods = listOf(
            Triple(CanonicalizationMethod.INCLUSIVE, DigestMethod.SHA256, SignatureMethod.RSA_SHA256),
            Triple(CanonicalizationMethod.INCLUSIVE_11, DigestMethod.SHA384, SignatureMethod.RSA_SHA384),
            Triple(CanonicalizationMethod.EXCLUSIVE, DigestMethod.SHA512, SignatureMethod.RSA_SHA512),
        )
        for ((algorithm, digest, signing) in methods) {
            val xml = SignedXmlFixture(method = signing, c14n = algorithm, digest = digest)
            xml.sign()
            assertTrue(algorithm, XadesInspector.inspect(xml.bytes()).signatures.single().signedDataIntact)
        }
    }
}
