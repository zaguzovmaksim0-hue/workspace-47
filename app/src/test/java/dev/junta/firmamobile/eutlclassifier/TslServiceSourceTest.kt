package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.eutlclassifier.EutlFixtures.leaf
import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TslServiceSourceTest {
    private val fixture = TslFixtures()
    private val pin = fixture.pin
    private val cert = leaf(compliance, keyUsage = KeyUsage.nonRepudiation)

    @Test
    fun signedRootAndPropertiesAuthenticateAnImmutableListAndStopAtObservationTime() {
        val xml = fixture.signed(entry(extension = rule("QCQSCDManagedOnBehalf")))
        val source = requireNotNull(TslServiceSource.load(xml, pin, event.plusSeconds(30)))
        xml.fill(0)
        val classifier = EutlClassifier(source)
        assertEquals(Profile.QES_CANDIDATE, classifier.classify(cert, event).profile)
        assertEquals(ServiceStatus.OUTSIDE_COVERAGE, classifier.classify(cert, event.plusNanos(1)).atSigning.status)
        val noMatch = leaf(compliance, keyUsage = KeyUsage.digitalSignature)
        assertEquals(Profile.SIGNATURE_QC_ONLY, classifier.classify(noMatch, event).profile)
    }

    @Test
    fun policyAndUsageMustBothMatchAndNoUnknownCriteriaAreTreatedAsUnconditional() {
        val policy = "<q:PolicySet><q:PolicyIdentifier><x:Identifier>0.4.0.194112.1.3</x:Identifier>" +
            "</q:PolicyIdentifier></q:PolicySet>"
        val xml = fixture.signed(entry(extension = rule("QCWithQSCD", policy)))
        val classifier = EutlClassifier(requireNotNull(TslServiceSource.load(xml, pin, event)))
        val matches = leaf(compliance, keyUsage = KeyUsage.nonRepudiation, policy = "0.4.0.194112.1.3")
        assertEquals(Profile.QES_CANDIDATE, classifier.classify(matches, event).profile)
        assertEquals(Profile.SIGNATURE_QC_ONLY, classifier.classify(cert, event).profile)
        val unsupported = fixture.signed(entry(extension = rule("QCWithQSCD", "<q:Unknown/>")))
        assertNull(TslServiceSource.load(unsupported, pin, event))
    }

    @Test
    fun signedRsaDocumentWithWithdrawalUsesHistoryWithoutExtendingTheFormerGrant() {
        val rsa = TslFixtures(rsa = true)
        val current = entry(since = event.toString(), status = withdrawn)
        val xml = rsa.signed(current, past = previous(), rootUri = "")
        val source = requireNotNull(TslServiceSource.load(xml, rsa.pin, event))
        val classifier = EutlClassifier(source)
        assertEquals(Profile.SIGNATURE_QC_ONLY, classifier.classify(cert, event.minusSeconds(1)).profile)
        val result = classifier.classify(cert, event)
        assertEquals(ServiceStatus.WITHDRAWN, result.atSigning.status)
        assertEquals(Profile.UNDETERMINED, result.profile)
        val namesake = fixture.signed(entry(cert = EutlFixtures.namesake))
        val unrelated = requireNotNull(TslServiceSource.load(namesake, pin, event))
        assertEquals(ServiceStatus.NOT_LISTED, EutlClassifier(unrelated).classify(cert, event).atSigning.status)
    }

    @Test
    fun exactTimestampServiceIdentityIsNotInferredFromTheIssuer() {
        val eku = listOf(KeyPurposeId.id_kp_timeStamping)
        val tsa = leaf(eku = eku)
        val xml = fixture.signed(entry(cert = tsa, type = tsaService), second = entry())
        val classifier = EutlClassifier(requireNotNull(TslServiceSource.load(xml, pin, event)))
        assertEquals(Profile.QTSA_CANDIDATE, classifier.classify(tsa, event).profile)
        assertEquals(ServiceStatus.NOT_LISTED, classifier.classify(leaf(eku = eku), event).atSigning.status)
    }

    @Test
    fun onlyExternallyAuthorizedFreshSignedTerritoryAndSequenceAreAccepted() {
        val xml = fixture.signed()
        val invalid = listOf(
            TslSignerPin(fixture.signer, "FR", 7, end),
            TslSignerPin(fixture.signer, "ES", 8, end),
            TslSignerPin(fixture.signer, "ES", 7, event),
            TslFixtures().pin,
        )
        for (wrong in invalid) assertNull(TslServiceSource.load(xml, wrong, event))
        assertNull(TslServiceSource.load(xml, pin, event.minusNanos(1)))
        assertNull(TslServiceSource.load(xml, pin, event.plusSeconds(3600)))
        assertNull(TslServiceSource.load(fixture.signed(next = end.toString()), pin, event))
        val otherSigner = fixture.signed(digestOf = EutlFixtures.namesake)
        assertNull(TslServiceSource.load(otherSigner, pin, event))
    }

    @Test
    fun changedServiceOrSignatureOrPropertiesAndUnsafeXmlAreRejected() {
        val text = String(fixture.signed(), Charsets.UTF_8)
        for (bad in listOf(
            text.replace(granted, withdrawn),
            text.replace("<ds:SignatureValue>", "<ds:SignatureValue>A"),
            text.replace("<x:SigningTime>$event", "<x:SigningTime>$start"),
            "<!DOCTYPE TrustServiceStatusList>$text",
            "<item>".repeat(65) + "</item>".repeat(65),
            "<root/>",
        )) {
            require(bad != text)
            assertNull(TslServiceSource.load(bad.toByteArray(), pin, event))
        }
        assertNull(TslServiceSource.load(ByteArray(2_097_153), pin, event))
    }

    @Test
    fun aDifferentHistoricalIdentityDuplicatePeriodOrUnknownCriticalExtensionFailsClosed() {
        val unknown = "<ServiceInformationExtensions><Extension Critical=\"true\"><unknown/>" +
            "</Extension></ServiceInformationExtensions>"
        for (bad in listOf(
            fixture.signed(entry(since = event.toString()), past = previous(EutlFixtures.namesake)),
            fixture.signed(entry(), past = previous()),
            fixture.signed(entry(extension = unknown)),
        )) assertNull(TslServiceSource.load(bad, pin, event))
    }

    @Test
    fun directIssuanceSupportsACurveOutsideTheDefaultSunEcSetUsingTheBundledProvider() {
        val provider = BundledBouncyCastle.provider
        val key = KeyPairGenerator.getInstance("EC", provider).apply {
            initialize(ECGenParameterSpec("brainpoolP256r1"))
        }.generateKeyPair()
        val ca = X500Name("CN=Offline brainpool issuer")
        val signer = JcaContentSignerBuilder("SHA256withECDSA").setProvider(provider)
        val issuer = JcaX509v3CertificateBuilder(ca, BigInteger.ONE, Date.from(start), Date.from(end), ca, key.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
            .build(signer.build(key.private))
        val issued = JcaX509v3CertificateBuilder(
            ca, BigInteger.valueOf(2), Date.from(start), Date.from(end), X500Name("CN=Subject"), cert.publicKey,
        ).addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.nonRepudiation))
            .addExtension(Extension.qCStatements, false, org.bouncycastle.asn1.DERSequence(compliance))
            .build(signer.build(key.private))
        val authority = JcaX509CertificateConverter().setProvider(provider).getCertificate(issuer)
        val signed = JcaX509CertificateConverter().getCertificate(issued)
        val result = EutlClassifier(source(signed, authority)).classify(signed, event)
        assertEquals(Profile.SIGNATURE_QC_ONLY, result.profile)
        val xml = fixture.signed(entry(cert = authority))
        val list = requireNotNull(TslServiceSource.load(xml, pin, event))
        assertEquals(Profile.SIGNATURE_QC_ONLY, EutlClassifier(list).classify(signed, event).profile)
    }

    @Test
    fun duplicateServicesAndUnprocessedNoncriticalScopeNeverGrantTrust() {
        val ambiguous = fixture.signed(second = entry())
        val duplicate = requireNotNull(TslServiceSource.load(ambiguous, pin, event))
        assertEquals(ServiceStatus.AMBIGUOUS, EutlClassifier(duplicate).classify(cert, event).atSigning.status)
        val uncertain = "<ServiceInformationExtensions><Extension Critical=\"false\"><unknown/>" +
            "</Extension></ServiceInformationExtensions>"
        val xml = fixture.signed(entry(extension = uncertain))
        val list = requireNotNull(TslServiceSource.load(xml, pin, event))
        assertEquals(ServiceStatus.UNKNOWN_SCOPE, EutlClassifier(list).classify(cert, event).atSigning.status)
    }
}
