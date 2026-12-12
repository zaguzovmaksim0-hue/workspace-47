package dev.junta.firmamobile.xadesinspector

import javax.xml.crypto.dsig.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XmlAdmissionTest {
    @Test
    fun missingMalformedAndOverBudgetXmlAreNotSigned() {
        fun state(text: String) = XadesInspector.inspect(text.toByteArray()).state
        assertEquals(XmlInspectionState.UNSIGNED, state("<request/>"))
        val bad = listOf(
            "", "<doc>", "<!DOCTYPE d><d/>", "<!DOCTYPE d [<!ENTITY a 'demo'>]><d>&a;</d>",
            "<d Id='same'><e ID='same'/></d>", "<a>".repeat(70) + "</a>".repeat(70),
            "<doc>" + "<e/>".repeat(20_001) + "</doc>",
        )
        bad.forEach { assertEquals(XmlInspectionState.MALFORMED, state(it)) }
        val oversized = ByteArray(XadesInspector.MAX_BYTES + 1)
        assertEquals(XmlInspectionState.LIMIT_EXCEEDED, XadesInspector.inspect(oversized).state)
        assertEquals(XmlInspectionState.LIMIT_EXCEEDED, XadesInspector.inspect("<d/>".toByteArray(), oversized).state)
        val signatures = "<d xmlns:s='$DSIG'>" + "<s:Signature/>".repeat(9) + "</d>"
        assertEquals(XmlInspectionState.LIMIT_EXCEEDED, state(signatures))
    }

    @Test
    fun onlySuppliedContentCanSatisfyAnExternalReference() {
        val xml = SignedXmlFixture()
        val signature = xml.sign()
        val reference = signature.first("Reference")
        for (uri in listOf("https://example.invalid/orig", "file:invoice", "document.pdf", "#xpointer(/)")) {
            reference.setAttribute("URI", uri)
            val report = XadesInspector.inspect(xml.bytes(), xml.original).signatures.single()
            assertEquals(XmlCheck.UNSUPPORTED_REFERENCE, report.references.first().digest)
            assertFalse(report.signedDataIntact)
        }
    }

    @Test
    fun unsupportedTransformsOrAlgorithmParametersAreNotSilentlyIgnored() {
        val xml = SignedXmlFixture()
        val signature = xml.sign()
        val transform = signature.first("Transform")
        transform.setAttribute("Algorithm", Transform.XPATH)
        val unsupported = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.UNSUPPORTED_TRANSFORM, unsupported.references.first().digest)
        val method = signature.first("CanonicalizationMethod")
        method.add("x:Parameter", XA)
        val params = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.UNSUPPORTED_TRANSFORM, params.signatureValue)
        assertFalse(params.signedDataIntact)
    }

    @Test
    fun referencesCannotExceedThePerSignatureLimit() {
        val xml = SignedXmlFixture()
        val info = xml.sign().first("SignedInfo")
        repeat(16) {
            val ref = info.first("Reference").cloneNode(true) as org.w3c.dom.Element
            ref.removeAttribute("Id")
            info.appendChild(ref)
        }
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.LIMIT_EXCEEDED, report.signatureValue)
        assertTrue(report.references.isEmpty())
        assertFalse(report.signedDataIntact)
    }

    @Test
    fun aValidXmlSignatureDoesNotProveTheCertificateDigestMatches() {
        val xml = SignedXmlFixture()
        xml.sign(certificate = SampleIdentity("secp256r1").certificate)
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.MATCH, report.signatureValue)
        assertTrue(report.references.all { it.digest == XmlCheck.MATCH })
        assertEquals(XmlCheck.MISMATCH, report.signedProperties)
        assertFalse(report.signedDataIntact)
    }

    @Test
    fun unverifiableSignedPropertiesNeverDowngradeToPlainXmlDsig() {
        val xml = SignedXmlFixture()
        val signature = xml.sign()
        val q = signature.first("QualifyingProperties", XA)
        q.setAttribute("Target", "#unrelated")
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.MATCH, report.signatureValue)
        assertTrue(report.references.all { it.digest == XmlCheck.MATCH })
        assertEquals(XmlCheck.MALFORMED, report.signedProperties)
        assertFalse(report.signedDataIntact)
        val untyped = SignedXmlFixture()
        untyped.sign(propertyType = null)
        assertFalse(XadesInspector.inspect(untyped.bytes()).signatures.single().signedDataIntact)
    }

    @Test
    fun externalQualifyingPropertiesDoNotBecomeUnqualifiedSignatures() {
        val xml = SignedXmlFixture()
        val signature = xml.sign(xades = false)
        val unverified = signature.add("ds:Object", DSIG).add("x:QualifyingPropertiesReference")
        unverified.setAttribute("URI", "properties.xml#props")
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.UNSUPPORTED_PROFILE, report.signedProperties)
        assertFalse(report.signedDataIntact)
    }

    @Test
    fun unsupportedPolicyIsNotInterpretedAsAnImplicitPolicy() {
        val xml = SignedXmlFixture()
        val signed = xml.sign().first("SignedSignatureProperties", XA)
        signed.add("x:SignaturePolicyIdentifier").add("x:UnknownPolicy")
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.UNSUPPORTED_PROFILE, report.signedProperties)
        assertFalse(report.signedDataIntact)
    }

    @Test
    fun refusesOversizeDecimalSerialBeforeConvertingToInteger() {
        val xml = SignedXmlFixture()
        val serial = xml.sign(legacy = true).first("X509SerialNumber")
        serial.textContent = "0".repeat(1024) + serial.textContent
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertEquals(XmlCheck.LIMIT_EXCEEDED, report.signedProperties)
        assertFalse(report.signedDataIntact)
    }
}
