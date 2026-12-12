package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.eutlclassifier.EutlFixtures.leaf
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERPrintableString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class SpanishQcProfileTest {
    private val retention = statement(3, ASN1Integer(15))
    private val disclosures = statement(5, DERSequence(arrayOf(location("es"), location("en"))))
    private val semantics = DERSequence(
        arrayOf(ASN1ObjectIdentifier("1.3.6.1.5.5.7.11.2"), DERSequence(ASN1ObjectIdentifier("0.4.0.194121.1.1"))),
    )

    @Test
    fun fnmtApCentralisedSignatureProfileRecognisesAncillaryStatementsWithoutOpeningUrls() {
        // Synthetic profile shaped like FNMT-RCM AC Administración Pública v2.8 §11, p.25.
        val cert = leaf(
            compliance, retention, device, qcType(1), disclosures, semantics,
            keyUsage = KeyUsage.nonRepudiation,
        )
        val result = EutlClassifier(source(cert)).classify(cert, event)
        assertEquals(QcClaims(Purpose.SIGNATURE, true, true), result.claims)
        assertEquals(Profile.QES_CANDIDATE, result.profile)
    }

    @Test
    fun mixedAuthenticationAndEmailEkusDoNotHideTheDeclaredPurposeOrProveDocumentUsage() {
        val cert = leaf(
            compliance, qcType(1), disclosures, retention,
            eku = listOf(KeyPurposeId.id_kp_emailProtection, KeyPurposeId.id_kp_clientAuth),
        )
        val result = EutlClassifier(source(cert)).classify(cert, event)
        assertEquals(Purpose.SIGNATURE, result.claims.purpose)
        assertEquals(QcIssue.INCOMPATIBLE_USAGE, result.claims.issue)
        assertEquals(Profile.UNDETERMINED, result.profile)
    }

    @Test
    fun documentSigningEkuSupportsTheExistingPurposeButDoesNotCreateOne() {
        val eku = listOf(KeyPurposeId.id_kp_documentSigning)
        val cert = leaf(compliance, qcType(2), eku = eku)
        val noClaims = leaf(eku = eku)
        assertEquals(Profile.SEAL_QC_ONLY, EutlClassifier(source(cert)).classify(cert, event).profile)
        assertEquals(Profile.UNDETERMINED, EutlClassifier(source(noClaims)).classify(noClaims, event).profile)
    }

    @Test
    fun ancillaryFieldsDoNotHideMalformedDataOrPromoteUnknownProfiles() {
        val bad = listOf(
            statement(3, DERPrintableString("15")),
            statement(3, ASN1Integer(-1)),
            statement(5, DERSequence()),
            statement(5, DERSequence(arrayOf(location("en"), location("EN")))),
            statement(5, DERSequence(location("english"))),
            statement(5, DERSequence(location("en", "file:///not-a-web-page"))),
            statement(8, DERSequence(ASN1Integer(0))),
        )
        for (extra in bad) {
            val cert = leaf(compliance, device, extra)
            val assessment = EutlClassifier(source(cert)).classify(cert, event)
            assertEquals(QcIssue.MALFORMED, assessment.claims.issue)
            assertEquals(Profile.UNDETERMINED, assessment.profile)
        }
    }

    @Test
    fun declaredIdentificationMethodDoesNotImplyADevice() {
        val method = statement(8, DERSequence(ASN1ObjectIdentifier("0.4.0.1862.1.8.4")))
        val cert = leaf(compliance, qcType(1), method)
        assertEquals(Profile.SIGNATURE_QC_ONLY, EutlClassifier(source(cert)).classify(cert, event).profile)
    }

    @Test
    fun arbitraryNestedDisclosureIsRejectedBeforeAsn1Decoding() {
        var nested = DERSequence()
        repeat(60) { nested = DERSequence(nested) }
        val value = DEROctetString(DERSequence(statement(5, nested)).encoded)
        assertEquals(QcIssue.MALFORMED, QcStatementReader.read(value.encoded).issue)
    }

    private fun location(language: String, url: String = "https://example.invalid/pds/$language.pdf") =
        DERSequence(arrayOf<ASN1Encodable>(DERIA5String(url), DERPrintableString(language)))
}
