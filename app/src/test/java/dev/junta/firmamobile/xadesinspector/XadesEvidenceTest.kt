package dev.junta.firmamobile.xadesinspector

import java.math.BigInteger
import java.time.Instant
import java.util.Date
import javax.xml.crypto.dsig.CanonicalizationMethod
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.tsp.MessageImprint
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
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
        val token = appendTimestamp(tokenFor(imprint()))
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
        val mismatch = inspect()
        assertEquals(listOf(XmlCheck.MISMATCH), mismatch.timestampImprints)
        assertEquals(XadesStructure.BASIC, mismatch.structure)
        appendTimestamp(tokenFor(imprint()))
        assertEquals(XadesStructure.LONG_TERM_MATERIAL_PRESENT, inspect().structure)
    }

    @Test
    fun legacyTimestampWithoutMethodUsesInclusiveCanonicalXmlNotExclusiveSignedInfo() {
        appendTimestamp(tokenFor(imprint(inclusive = true)), method = null)
        appendTimestamp(tokenFor(imprint()), method = null)
        val report = inspect()
        assertEquals(listOf(XmlCheck.MATCH, XmlCheck.MISMATCH), report.timestampImprints)
        assertEquals(XadesStructure.TIMESTAMP_PRESENT, report.structure)
    }

    @Test
    fun matchingImprintWithoutAnAuthenticatedTsaSignerNeverPromotesEvidence() {
        appendTimestamp(tokenFor(imprint(), TokenCase.WRONG_KEY))
        appendTimestamp(tokenFor(imprint(), TokenCase.NO_CERTIFICATE))
        appendTimestamp(tokenFor(imprint(), TokenCase.EXPIRED))
        val report = inspect()
        assertEquals(3, report.timestampImprints.size)
        assertTrue(report.timestampImprints.all { it == XmlCheck.MALFORMED || it == XmlCheck.MISMATCH })
        assertEquals(XadesStructure.BASIC, report.structure)
    }

    @Test
    fun tsaCertificateMayBeInTheLocalXadesValuesInsteadOfTheToken() {
        appendTimestamp(tokenFor(imprint(), TokenCase.XADES_CERTIFICATE))
        val report = inspect()
        assertEquals(1, report.embeddedCertificates)
        assertEquals(listOf(XmlCheck.MATCH), report.timestampImprints)
        assertEquals(XadesStructure.TIMESTAMP_PRESENT, report.structure)
    }

    @Test
    fun aValidCmsSignatureDoesNotTurnAnEmailCertificateIntoATimestampingCertificate() {
        appendTimestamp(signedCms(KeyPurposeId.id_kp_emailProtection))
        val rejected = inspect()
        assertEquals(listOf(XmlCheck.MISMATCH), rejected.timestampImprints)
        assertEquals(XadesStructure.BASIC, rejected.structure)
        appendTimestamp(signedCms(KeyPurposeId.id_kp_timeStamping))
        assertEquals(listOf(XmlCheck.MISMATCH, XmlCheck.MATCH), inspect().timestampImprints)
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
        assertEquals(XadesStructure.BASIC, info.structure)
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

    private fun imprint(inclusive: Boolean = false): ByteArray {
        val value = signature.first("SignatureValue").textContent.replace("\r", "&#xD;")
        // The independent fixture's ancestor bindings are included only for Canonical XML 1.0.
        val namespaces = if (inclusive) {
            """xmlns:doc="urn:demo" xmlns:ds="$DSIG" xmlns:extra="urn:unused""""
        } else {
            """xmlns:ds="$DSIG""""
        }
        return hashed("<ds:SignatureValue $namespaces>$value</ds:SignatureValue>".toByteArray())
    }

    private fun appendTimestamp(bytes: ByteArray, method: String? = CanonicalizationMethod.EXCLUSIVE): Element {
        val stamp = unsigned.add("x:SignatureTimeStamp")
        if (method != null) stamp.add("ds:CanonicalizationMethod", DSIG).setAttribute("Algorithm", method)
        return stamp.add("x:EncapsulatedTimeStamp", XA, bytes.b64())
    }

    private enum class TokenCase { VALID, WRONG_KEY, NO_CERTIFICATE, XADES_CERTIFICATE, EXPIRED }

    private fun tokenFor(digest: ByteArray, case: TokenCase = TokenCase.VALID): ByteArray {
        val keys = SampleIdentity("secp256r1").keys
        val tokenKeys = if (case == TokenCase.WRONG_KEY) SampleIdentity("secp256r1").keys else keys
        val tsa = X500Name("CN=Generated TSA")
        val issued = Date.from(Instant.parse("2026-04-30T08:13:00Z"))
        val until = if (case == TokenCase.EXPIRED) Date(1000) else Date(4102444800000L)
        val cert = JcaX509v3CertificateBuilder(tsa, BigInteger.ONE, Date(0), until, tsa, keys.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private))
        val calculators = JcaDigestCalculatorProviderBuilder().build()
        val sha = NISTObjectIdentifiers.id_sha256
        val attrs = AttributeTable(Attribute(CMSAttributes.signingTime, DERSet(Time(issued))))
        val signer = JcaSignerInfoGeneratorBuilder(calculators)
            .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(attrs))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(tokenKeys.private), cert)
        val generator = TimeStampTokenGenerator(
            signer, calculators.get(AlgorithmIdentifier(sha)), ASN1ObjectIdentifier("1.2.3.4"),
        )
        generator.addCertificates(CollectionStore(listOf(cert)))
        if (case == TokenCase.XADES_CERTIFICATE) {
            unsigned.add("x:CertificateValues").add("x:EncapsulatedX509Certificate", XA, cert.encoded.b64())
        }
        val request = TimeStampRequestGenerator().apply {
            setCertReq(case != TokenCase.NO_CERTIFICATE && case != TokenCase.XADES_CERTIFICATE)
        }
        return generator.generate(request.generate(sha, digest), BigInteger.TWO, issued).getEncoded(ASN1Encoding.DER)
    }

    // Build CMS directly because a conforming TimeStampTokenGenerator rejects a non-TSA EKU at source.
    private fun signedCms(purpose: KeyPurposeId): ByteArray {
        val keys = SampleIdentity("secp256r1").keys
        fun sign() = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
        val name = X500Name("CN=Synthetic CMS")
        val cert = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(0), Date(4102444800000L), name, keys.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(purpose))
            .build(sign())
        val date = Date.from(Instant.parse("2026-04-30T08:13:00Z"))
        val binding = SigningCertificateV2(ESSCertIDv2(hashed(cert.encoded)))
        val attrs = AttributeTable(Attribute(CMSAttributes.signingTime, DERSet(Time(date))))
            .add(PKCSObjectIdentifiers.id_aa_signingCertificateV2, binding)
        val signer = JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
            .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(attrs))
            .build(sign(), cert)
        val info = TSTInfo(
            ASN1ObjectIdentifier("1.2.3.4"),
            MessageImprint(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256), imprint()),
            ASN1Integer(1L), ASN1GeneralizedTime(date), null, null, null, null, null,
        )
        val content = CMSProcessableByteArray(PKCSObjectIdentifiers.id_ct_TSTInfo, info.getEncoded(ASN1Encoding.DER))
        return CMSSignedDataGenerator().apply {
            addSignerInfoGenerator(signer)
            addCertificate(cert)
        }.generate(content, true).getEncoded(ASN1Encoding.DER)
    }
}
