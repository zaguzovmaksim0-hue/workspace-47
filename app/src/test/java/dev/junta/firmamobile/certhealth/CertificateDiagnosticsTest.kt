package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.certhealth.SyntheticPfx as Fixture
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateDiagnosticsTest {
    private fun health(cert: X509Certificate, now: Instant = Fixture.now) =
        report(Fixture.pfx(listOf(cert), certCipher = null), now).certificates.single()

    @Test fun boundsAreInclusiveToTheInstantAndNeverReadTheWallClock() {
        val cert = Fixture.leaf()
        val cases = mapOf(
            Fixture.start.minusNanos(1) to TimeStatus.NOT_YET_VALID,
            Fixture.start to TimeStatus.CURRENT,
            Fixture.end to TimeStatus.CURRENT,
            Fixture.end.plusNanos(1) to TimeStatus.EXPIRED,
        )
        for ((now, expected) in cases) assertEquals(expected, health(cert, now).period.status)
        val reversed = health(Fixture.leaf(before = Fixture.end, after = Fixture.start))
        assertEquals(TimeStatus.INVALID_PERIOD, reversed.period.status)
        assertNull(reversed.renewal.source)
        val after2050 = Instant.parse("2052-02-29T09:11:12Z")
        assertEquals(after2050, health(Fixture.leaf(after = after2050)).period.notAfter)
    }

    @Test fun allUsageBitPairsAndAbsentExtensionsStayIndependentOfEku() {
        val usages = mapOf(
            KeyUsage.keyEncipherment to (UsageFlag.NOT_SET to UsageFlag.NOT_SET),
            KeyUsage.digitalSignature to (UsageFlag.SET to UsageFlag.NOT_SET),
            KeyUsage.nonRepudiation to (UsageFlag.NOT_SET to UsageFlag.SET),
            (KeyUsage.digitalSignature or KeyUsage.nonRepudiation) to (UsageFlag.SET to UsageFlag.SET),
            null to (UsageFlag.ABSENT to UsageFlag.ABSENT),
        )
        val purposes = mapOf(
            null to ClientAuth.ABSENT,
            listOf(KeyPurposeId.id_kp_serverAuth) to ClientAuth.EXCLUDED,
            listOf(KeyPurposeId.anyExtendedKeyUsage) to ClientAuth.ANY_PURPOSE,
            listOf(KeyPurposeId.id_kp_clientAuth, KeyPurposeId.anyExtendedKeyUsage) to ClientAuth.EXPLICIT,
        )
        for ((usage, expected) in usages) for ((purposesList, eku) in purposes) {
            val actual = health(Fixture.leaf(usage = usage, clientPurposes = purposesList)).usage
            assertEquals(CertificateUsage(expected.first, expected.second, eku), actual)
        }
    }

    @Test fun emptyOrMalformedRestrictionsAreNotTreatedAsAbsent() {
        val cert = Fixture.leaf(usage = 0, policies = emptyList(), clientPurposes = null) {
            addExtension(Extension.certificatePolicies, false, DERSequence())
            addExtension(Extension.extendedKeyUsage, false, DERSequence())
        }
        val health = health(cert)
        assertEquals(ClientAuth.UNREADABLE, health.usage.clientAuth)
        assertEquals(UsageFlag.UNREADABLE, health.usage.digitalSignature)
        assertEquals(UsageFlag.UNREADABLE, health.usage.contentCommitment)
        assertEquals(PolicyHint.UNREADABLE, health.policy)
    }

    @Test fun officialGuidanceDoesNotPromiseRenewalAndChangesAtSixtyDaysAndExpiry() {
        val cert = Fixture.leaf(before = Fixture.now.minus(90, ChronoUnit.DAYS))
        val window = Fixture.end.minus(60, ChronoUnit.DAYS)
        val early = health(cert, window.minusNanos(1)).renewal
        assertEquals(RenewalStep.REVIEW_IN_FINAL_60_DAYS, early.steps.last())
        val review = health(cert, window).renewal
        assertEquals(OfficialGuide.CITIZEN_RENEWAL, review.source)
        assertTrue(RenewalStep.CHECK_REVOCATION_AND_IDENTIFICATION_REQUIREMENTS in review.steps)
        assertTrue(RenewalStep.REQUEST_WITH_CURRENT_CERTIFICATE_IF_ELIGIBLE in review.steps)
        assertEquals(RenewalStep.DOWNLOAD_INSTALL_AND_BACK_UP, review.steps.last())
        val expired = health(cert, Fixture.end.plusSeconds(1)).renewal
        assertEquals(OfficialGuide.CITIZEN_APPLICATION, expired.source)
        assertEquals(RenewalStep.APPLY_FOR_NEW_CERTIFICATE, expired.steps.last())
        assertFalse(RenewalStep.REQUEST_WITH_CURRENT_CERTIFICATE_IF_ELIGIBLE in expired.steps)
        for (id in 1..3) {
            val representative = health(Fixture.leaf(policies = listOf("1.3.6.1.4.1.5734.3.11.$id")))
            assertEquals(PolicyHint.FNMT_REPRESENTATIVE, representative.policy)
            assertEquals(OfficialGuide.REPRESENTATION, representative.renewal.source)
            assertTrue(RenewalStep.VERIFY_REPRESENTATION_TYPE_AND_AUTHORITY in representative.renewal.steps)
        }
    }

    @Test fun dnieIsPublicMetadataOnlyAndNotAnExportableCardKey() {
        val signature = Fixture.leaf(
            policies = listOf(Fixture.DNIE_SIGNING), usage = KeyUsage.nonRepudiation, clientPurposes = null,
        )
        val auth = Fixture.leaf(
            policies = listOf(Fixture.DNIE_AUTH), usage = KeyUsage.digitalSignature, clientPurposes = null,
        )
        val report = report(Fixture.pfx(listOf(signature, auth, Fixture.issuer, Fixture.root)))
        assertTrue(report.sections.all { it.keyBags.isEmpty() })
        assertEquals(listOf(PolicyHint.DNIE_SIGNATURE, PolicyHint.DNIE_AUTHENTICATION), report.certificates.map { it.policy })
        for (metadata in report.certificates) {
            assertEquals(ClientAuth.ABSENT, metadata.usage.clientAuth)
            assertEquals(OfficialGuide.DNIE, metadata.renewal.source)
            assertEquals(RenewalStep.DNIE_CARD_KEY_CANNOT_BE_EXPORTED_TO_PFX, metadata.renewal.steps.first())
            assertEquals(RenewalStep.RENEW_AT_DNIE_UPDATE_POINT, metadata.renewal.steps.last())
        }
    }

    @Test fun labelsPolicyPrefixesAndConflictingClaimsCannotPickAProfile() {
        val cases = mapOf(
            emptyList<String>() to PolicyHint.ABSENT,
            listOf(Fixture.PERSONAL + ".7") to PolicyHint.UNRECOGNIZED,
            listOf("2.16.724.1.2.2.2.11") to PolicyHint.UNRECOGNIZED,
            listOf(Fixture.PERSONAL, Fixture.REPRESENTATIVE) to PolicyHint.CONFLICTING,
            listOf(Fixture.DNIE_SIGNING, Fixture.DNIE_AUTH) to PolicyHint.CONFLICTING,
        )
        for ((oids, expected) in cases) {
            val leaf = health(Fixture.leaf(policies = oids))
            assertEquals(expected, leaf.policy)
            assertNull(leaf.renewal.source)
            assertEquals(listOf(RenewalStep.CONFIRM_ISSUER_AND_PROFILE), leaf.renewal.steps)
        }
    }
}
