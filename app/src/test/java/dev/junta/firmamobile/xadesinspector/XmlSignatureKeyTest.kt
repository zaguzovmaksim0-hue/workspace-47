package dev.junta.firmamobile.xadesinspector

import java.math.BigInteger
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.xml.crypto.dsig.SignatureMethod
import kotlin.random.Random
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class XmlSignatureKeyTest {
    @Test
    fun actualVerifyingLeafWinsRegardlessOfIssuerAndOtherCertificateOrder() {
        val issuer = SampleIdentity("secp256r1")
        val signer = SampleIdentity("secp256r1")
        val root = issuer.issue(issuer.keys.public, 1, ca = true)
        val leaf = issuer.issue(signer.keys.public, 2)
        val unrelated = issuer.issue(SampleIdentity("secp256r1").keys.public, 3)
        val xml = SignedXmlFixture(signer, SignatureMethod.ECDSA_SHA256)
        val key = xml.sign(certificate = leaf).first("KeyInfo")
        val random = Random(3161)
        repeat(16) { iteration ->
            val certs = listOf(root, unrelated, leaf)
            val order = if (iteration == 0) certs else certs.shuffled(random)
            key.textContent = ""
            val data = key.add("ds:X509Data", DSIG)
            order.forEach { data.addCertificate(it) }
            val report = xml.report()
            assertEquals(XmlCheck.MATCH, report.signatureValue)
            assertEquals(XmlCheck.MATCH, report.signedProperties)
            assertTrue(report.signedDataIntact)
            assertEquals(TrustAssessment.NOT_EVALUATED, report.trust)
        }
    }

    @Test
    fun repeatedCertificatesAreNotAmbiguousButDistinctLeavesUsingTheSameKeyAre() {
        val signer = SampleIdentity("secp256r1")
        val xml = SignedXmlFixture(signer, SignatureMethod.ECDSA_SHA256)
        val key = xml.sign(xades = false).first("KeyInfo")
        val other = key.add("ds:X509Data", DSIG)
        other.addCertificate(signer.certificate)
        assertTrue(xml.report().signedDataIntact)
        other.addCertificate(signer.issue(signer.keys.public, 4))
        assertFalse(xml.report().signedDataIntact)
    }

    @Test
    fun caOnlyAndOversizedCertificateListsCannotProvideAValidSigningLeaf() {
        val signer = SampleIdentity("secp256r1")
        val xml = SignedXmlFixture(signer, SignatureMethod.ECDSA_SHA256)
        val data = xml.sign(xades = false).first("X509Data")
        data.textContent = ""
        data.addCertificate(signer.issue(signer.keys.public, 1, ca = true))
        assertFalse(xml.report().signedDataIntact)
        repeat(8) { data.addCertificate(signer.certificate) }
        assertEquals(XmlCheck.UNSUPPORTED_KEY, xml.report().signatureValue)
    }

    @Test
    fun standardEcKeyValueMustAgreeWithBothTheNamedCurveAndThePublicPoint() {
        val curves = mapOf(
            "secp256r1" to SignatureMethod.ECDSA_SHA256,
            "secp384r1" to SignatureMethod.ECDSA_SHA384,
            "secp521r1" to SignatureMethod.ECDSA_SHA512,
        )
        for ((curve, method) in curves) {
            val signer = SampleIdentity(curve)
            val xml = SignedXmlFixture(signer, method)
            val key = xml.sign(keyValue = true).first("KeyInfo")
            key.add("ds:X509Data", DSIG).addCertificate(signer.certificate)
            assertTrue(curve, xml.report().signedDataIntact)

            val named = key.first("NamedCurve", DSIG11)
            val original = named.getAttribute("URI")
            named.setAttribute("URI", "urn:oid:1.2.3.4")
            assertFalse(curve, xml.report().signedDataIntact)
            named.setAttribute("URI", original)
            val other = SignedXmlFixture(SampleIdentity(curve), method).sign(keyValue = true)
            key.first("PublicKey", DSIG11).textContent = other.first("PublicKey", DSIG11).textContent
            assertFalse(curve, xml.report().signedDataIntact)
        }
    }

    private fun SignedXmlFixture.report(): XmlSignatureReport = XadesInspector.inspect(bytes()).signatures.single()

    private fun Element.addCertificate(cert: X509Certificate) {
        add("ds:X509Certificate", DSIG, cert.encoded.b64())
    }

    private fun SampleIdentity.issue(subjectKey: PublicKey, serial: Long, ca: Boolean = false): X509Certificate {
        val issuer = X500Name("CN=Generated issuer")
        val subject = if (ca) issuer else X500Name("CN=Generated signer $serial")
        val certificate = JcaX509v3CertificateBuilder(
            issuer, BigInteger.valueOf(serial), Date(0), Date(4102444800000L), subject, subjectKey,
        ).addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private))
        return JcaX509CertificateConverter().getCertificate(certificate)
    }

    private companion object {
        const val DSIG11 = "http://www.w3.org/2009/xmldsig11#"
    }
}
