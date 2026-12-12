package dev.junta.firmamobile.xadesinspector

import javax.xml.crypto.dsig.CanonicalizationMethod
import javax.xml.crypto.dsig.SignatureMethod
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XmlCoverageTest {
    @Test
    fun namedCurvesVerifyTheRawXmlSignatureOnTheirOwnDomain() {
        val curves = mapOf(
            "secp256r1" to SignatureMethod.ECDSA_SHA256,
            "secp384r1" to SignatureMethod.ECDSA_SHA384,
            "secp521r1" to SignatureMethod.ECDSA_SHA512,
        )
        for ((curve, method) in curves) {
            val xml = SignedXmlFixture(SampleIdentity(curve), method)
            xml.sign()
            val report = XadesInspector.inspect(xml.bytes()).signatures.single()
            assertEquals(curve, XmlCheck.MATCH, report.signatureValue)
            assertTrue(report.signedDataIntact)
        }
    }

    @Test
    fun bareRsaPlainXmlDsigCannotConveyCertificateTrustOrXades() {
        val xml = SignedXmlFixture()
        xml.sign(xades = false, keyValue = true)
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertTrue(report.coversDocument)
        assertNull(report.evidence)
        assertNull(report.signedProperties)
        assertEquals(TrustAssessment.NOT_EVALUATED, report.trust)
    }

    @Test
    fun separateSignaturesRemainIndependentEvenWhenOneIsBroken() {
        val xml = SignedXmlFixture()
        xml.sign(PackageKind.FRAGMENT, serial = "a")
        val second = xml.sign(PackageKind.FRAGMENT, serial = "b")
        val results = XadesInspector.inspect(xml.bytes()).signatures
        assertEquals(2, results.size)
        assertTrue(results.all { it.signedDataIntact && !it.coversDocument })
        second.first("SignatureValue").textContent = ByteArray(256).b64()
        val after = XadesInspector.inspect(xml.bytes()).signatures
        assertTrue(after[0].signedDataIntact)
        assertFalse(after[1].signedDataIntact)
    }

    @Test
    fun urnOriginalIsRequiredNeverLookedUpAndComparedToTheDigest() {
        val xml = SignedXmlFixture()
        xml.sign(PackageKind.DETACHED)
        val wire = xml.bytes()
        fun report(bytes: ByteArray?) = XadesInspector.inspect(wire, bytes).signatures.single()
        assertEquals(XmlCheck.ORIGINAL_REQUIRED, report(null).references.first().digest)
        assertEquals(XmlCheck.MISMATCH, report("unrelated".toByteArray()).references.first().digest)
        val intact = report(xml.original)
        assertTrue(intact.signedDataIntact)
        assertFalse(intact.coversDocument)
        assertEquals(XmlCoverage.DETACHED, intact.references.first().coverage)
        assertEquals("Documento digital", String(xml.original))
    }

    @Test
    fun base64TransformsDecodeBytesWithoutAssertingCoverageOfOuterAttributes() {
        val xml = SignedXmlFixture()
        xml.sign(PackageKind.BASE64, legacy = true)
        xml.data.setAttribute("category", "invoice")
        xml.data.textContent = xml.data.textContent.chunked(5).joinToString("\n")
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCoverage.BASE64_CONTENT, report.references.first().coverage)
        assertEquals(false, report.evidence?.signingCertificateV2)
        assertTrue(report.signedDataIntact)
        assertFalse(report.coversDocument)
        xml.data.textContent = "other".toByteArray().b64()
        assertFalse(XadesInspector.inspect(xml.bytes()).signatures.single().signedDataIntact)
    }

    @Test
    fun fullDocumentIncludesInstructionsButExcludesCommentsAndOnlyTheSignatureNode() {
        val xml = SignedXmlFixture()
        val signature = xml.sign(transform = null)
        xml.root.insertBefore(signature, xml.root.firstChild)
        xml.root.appendChild(xml.document.createComment("not part of the reference"))
        assertTrue(XadesInspector.inspect(xml.bytes()).signatures.single().coversDocument)
        for (node in listOf(xml.document.firstChild, xml.document.lastChild)) {
            val original = node.nodeValue
            node.nodeValue = "changed"
            val report = XadesInspector.inspect(xml.bytes()).signatures.single()
            assertEquals(XmlCheck.MISMATCH, report.references.first().digest)
            node.nodeValue = original
        }
    }

    @Test
    fun seededEditsOnlyAffectTheCoveredSubtreeIncludingWhenC14nIsImplicit() {
        val seed = Random(120706)
        for (algorithm in listOf(CanonicalizationMethod.EXCLUSIVE, CanonicalizationMethod.INCLUSIVE, null)) {
            val xml = SignedXmlFixture()
            xml.sign(PackageKind.FRAGMENT, transform = algorithm)
            val before = xml.data.textContent
            repeat(96) { iteration ->
                val changeBody = seed.nextBoolean()
                val replacement = "Resolución ñ/&< ${seed.nextLong()}"
                xml.data.textContent = if (changeBody) replacement else before
                xml.outside.textContent = replacement
                val report = XadesInspector.inspect(xml.bytes()).signatures.single()
                assertEquals("algorithm=$algorithm iteration=$iteration", !changeBody, report.signedDataIntact)
                assertEquals(XmlCheck.MATCH, report.signatureValue)
                assertFalse(report.coversDocument)
            }
        }
    }
}
