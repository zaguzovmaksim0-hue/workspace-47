package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.eutlclassifier.EutlFixtures.leaf
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EutlClassifierTest {
    @Test
    fun selfClaimsAndUnknownProvidersNeverEstablishEvenAQualifiedCandidate() {
        val certificate = leaf(compliance, qcType(1), device)
        val offline = EutlClassifier().classify(certificate, event)
        assertEquals(QcClaims(Purpose.SIGNATURE, true, true), offline.claims)
        assertEquals(ServiceStatus.UNVERIFIED, offline.atSigning.status)
        assertEquals(Profile.UNDETERMINED, offline.profile)
        val unknown = EutlClassifier { emptyList() }.classify(certificate, event)
        assertEquals(ServiceStatus.NOT_LISTED, unknown.atSigning.status)
        assertEquals(Profile.UNDETERMINED, unknown.profile)
    }

    @Test
    fun grantedIssuerCannotUpgradeWebsiteTypeOnlyOrMissingStatements() {
        for (certificate in listOf(leaf(qcType(2)), leaf(compliance, qcType(3)), leaf())) {
            val result = EutlClassifier(source(certificate)).classify(certificate, event)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }

    @Test
    fun distinguishesCertificatePurposeAndDeviceEvidenceWithoutAnAdesFallback() {
        for ((number, expected) in listOf(1 to Profile.QES_CANDIDATE, 2 to Profile.QSEAL_CANDIDATE)) {
            val certificate = leaf(compliance, qcType(number), device)
            val result = EutlClassifier(source(certificate)).classify(certificate, event)
            assertEquals(expected, result.profile)
            assertEquals(DeviceEvidence.CERTIFICATE, result.atSigning.device)
        }
        val noDevice = leaf(compliance, keyUsage = KeyUsage.nonRepudiation)
        val result = EutlClassifier(source(noDevice)).classify(noDevice, event)
        assertEquals(Profile.SIGNATURE_QC_ONLY, result.profile)
        assertEquals(DeviceEvidence.UNKNOWN, result.atSigning.device)
        val seal = leaf(compliance, qcType(2))
        assertEquals(Profile.SEAL_QC_ONLY, EutlClassifier(source(seal)).classify(seal, event).profile)
    }

    @Test
    fun exactServiceIdentityIsCheckedNotJustIssuerNameOrPriorResultForAnotherCertificate() {
        val certificate = leaf(compliance, device)
        val sameName = source(certificate, EutlFixtures.namesake)
        val wrongLeaf = source(leaf(compliance, device))
        for (verified in listOf(sameName, wrongLeaf, source(certificate, certificate))) {
            val result = EutlClassifier(verified).classify(certificate, event)
            assertEquals(ServiceStatus.IDENTITY_MISMATCH, result.atSigning.status)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }

    @Test
    fun tsaRequiresCriticalExclusiveTimestampEkuAndExactListedSigner() {
        val eku = listOf(KeyPurposeId.id_kp_timeStamping)
        val tsa = leaf(eku = eku)
        val trusted = EutlClassifier(source(tsa, tsa, tsaService)).classify(tsa, event)
        assertEquals(Purpose.TIME_STAMP, trusted.claims.purpose)
        assertFalse(trusted.claims.compliant)
        assertEquals(Profile.QTSA_CANDIDATE, trusted.profile)
        assertEquals(ServiceStatus.GRANTED, trusted.atSigning.status)
        val other = leaf(eku = eku)
        val mismatch = EutlClassifier(source(tsa, other, tsaService)).classify(tsa, event)
        assertEquals(ServiceStatus.IDENTITY_MISMATCH, mismatch.atSigning.status)
        assertEquals(Profile.UNDETERMINED, EutlClassifier(source(tsa)).classify(tsa, event).profile)
        val invalid = listOf(
            leaf(eku = eku, criticalEku = false),
            leaf(eku = eku + KeyPurposeId.id_kp_clientAuth),
            leaf(compliance, device, eku = eku),
        )
        for (cert in invalid) {
            val result = EutlClassifier(source(cert, cert, tsaService)).classify(cert, event)
            assertEquals(QcIssue.INCOMPATIBLE_USAGE, result.claims.issue)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }

    @Test
    fun criticalQcOrIncompatibleUsageNeverClassified() {
        val invalid = listOf(
            leaf(compliance, device, criticalQc = true),
            leaf(compliance, device, keyUsage = KeyUsage.keyEncipherment),
            leaf(compliance, device, eku = listOf(KeyPurposeId.id_kp_clientAuth)),
            EutlFixtures.issuer,
        )
        for (cert in invalid) {
            val result = EutlClassifier(source(cert)).classify(cert, event)
            assertTrue(result.claims.issue != null)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }

    @Test
    fun certificateValidityIsInclusiveButNotSubstitutedForServiceStatus() {
        val cert = leaf(compliance, device)
        val history = listOf(period(start.minusSeconds(5), end.plusSeconds(5)))
        val classifier = EutlClassifier(source(cert, history = history))
        for (instant in listOf(start, end)) {
            assertEquals(Profile.QES_CANDIDATE, classifier.classify(cert, instant).profile)
        }
        for (instant in listOf(start.minusNanos(1), end.plusNanos(1))) {
            val result = classifier.classify(cert, instant)
            assertFalse(result.inValidityWindow)
            assertEquals(ServiceStatus.GRANTED, result.atSigning.status)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }
}
