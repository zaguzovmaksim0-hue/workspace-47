package dev.junta.firmamobile.xadesinspector

import java.math.BigInteger
import java.util.Date
import javax.xml.crypto.dsig.CanonicalizationMethod
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class XadesEvidenceTest {
    private val xml = SignedXmlFixture()
    private val signature = xml.sign()
    private val unsigned = signature.first("QualifyingProperties", XA)
        .add("x:UnsignedProperties").add("x:UnsignedSignatureProperties")

    @Test
    fun actualTimeStampBindsCanonicalizedSignatureNotTrustOrRevocationStatus() {
        // Exclusive C14N of this exact leaf and its visibly used ds namespace.
        val value = signature.first("SignatureValue").textContent.replace("\r", "&#xD;")
        val canonical = "<ds:SignatureValue xmlns:ds=\"$DSIG\">$value</ds:SignatureValue>"
        val token = appendTimestamp(tokenFor(hashed(canonical.toByteArray())))
        val timestamp = inspect()
        assertEquals(XadesStructure.TIMESTAMP_PRESENT, timestamp.structure)
        assertEquals(listOf(XmlCheck.MATCH), timestamp.timestampImprints)

        val certificate = xml.identity.certificate
        val crl = JcaX509v2CRLBuilder(certificate, Date(0))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(xml.identity.keys.private))
        unsigned.add("x:CertificateValues").add("x:EncapsulatedX509Certificate", XA, certificate.encoded.b64())
        unsigned.add("x:RevocationValues").add("x:CRLValues").add("x:EncapsulatedCRLValue", XA, crl.encoded.b64())
        val lt = inspect()
        assertEquals(XadesStructure.LONG_TERM_MATERIAL_PRESENT, lt.structure)
        assertEquals(1, lt.embeddedCertificates)
        assertEquals(1, lt.embeddedRevocations)
        token.textContent = tokenFor(hashed("not the signature".toByteArray())).b64()
        assertEquals(listOf(XmlCheck.MISMATCH), inspect().timestampImprints)
    }

    @Test
    fun accidentalMarkerOrUnrelatedBytesDoNotCertifyLongTermMaterial() {
        appendTimestamp("not a time stamp".toByteArray())
        val certificate = xml.identity.certificate.encoded.b64()
        unsigned.add("x:CertificateValues").add("x:EncapsulatedX509Certificate", XA, certificate)
        // An ordinary certificate is not a CRL.
        unsigned.add("x:RevocationValues").add("x:CRLValues").add("x:EncapsulatedCRLValue", XA, certificate)
        val info = inspect()
        assertEquals(listOf(XmlCheck.MALFORMED), info.timestampImprints)
        assertEquals(0, info.embeddedRevocations)
        assertEquals(XadesStructure.TIMESTAMP_PRESENT, info.structure)
    }

    @Test
    fun copiedTimeEvidenceOutsideUnsignedSignaturePropertiesIsNotCounted() {
        unsigned.add("x:Other").add("x:SignatureTimeStamp").add("x:EncapsulatedTimeStamp", XA, "AA==")
        assertEquals(XadesStructure.BASIC, inspect().structure)
    }

    private fun inspect(): XadesEvidence {
        val report = XadesInspector.inspect(xml.bytes()).signatures.single()
        assertTrue(report.signedDataIntact)
        assertEquals(TrustAssessment.NOT_EVALUATED, report.trust)
        return requireNotNull(report.evidence)
    }

    private fun appendTimestamp(bytes: ByteArray): Element {
        val stamp = unsigned.add("x:SignatureTimeStamp")
        stamp.add("ds:CanonicalizationMethod", DSIG).setAttribute("Algorithm", CanonicalizationMethod.EXCLUSIVE)
        return stamp.add("x:EncapsulatedTimeStamp", XA, bytes.b64())
    }

    private fun tokenFor(digest: ByteArray): ByteArray {
        val keys = SampleIdentity("secp256r1").keys
        fun signer() = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
        val tsa = X500Name("CN=Generated TSA")
        val cert = JcaX509v3CertificateBuilder(tsa, BigInteger.ONE, Date(0), Date(4102444800000L), tsa, keys.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(signer())
        val calculators = JcaDigestCalculatorProviderBuilder().build()
        val sha = NISTObjectIdentifiers.id_sha256
        val generator = TimeStampTokenGenerator(
            JcaSignerInfoGeneratorBuilder(calculators).build(signer(), cert),
            calculators.get(AlgorithmIdentifier(sha)), ASN1ObjectIdentifier("1.2.3.4"),
        )
        val request = TimeStampRequestGenerator().generate(sha, digest)
        return generator.generate(request, BigInteger.TWO, Date(1000)).getEncoded(ASN1Encoding.DER)
    }
}
