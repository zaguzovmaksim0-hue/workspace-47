package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.eutlclassifier.EutlFixtures.leaf
import java.math.BigInteger
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERPrintableString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class QcCompatibilityTest {
    private val email = KeyPurposeId.id_kp_emailProtection
    private val client = KeyPurposeId.id_kp_clientAuth

    @Test
    fun legacyEkuNeedsContentCommitmentComplianceAndAnAuthenticatedIssuer() {
        for (eku in listOf(null, listOf(email), listOf(client), listOf(email, client))) {
            val cert = leaf(compliance, device, qcType(1), keyUsage = KeyUsage.nonRepudiation, eku = eku)
            val result = EutlClassifier(source(cert)).classify(cert, event)
            assertEquals(Profile.QES_CANDIDATE, result.profile)
            assertEquals(eku != null, result.claims.restrictedEku)
            assertEquals(Profile.UNDETERMINED, EutlClassifier().classify(cert, event).profile)
            assertEquals(Profile.UNDETERMINED, EutlClassifier(source(cert, EutlFixtures.namesake))
                .classify(cert, event).profile)
        }
    }

    @Test
    fun legacyEkuCannotConferQualificationOrOverrideIncompatibleUses() {
        val invalid = listOf(
            leaf(compliance, device, eku = listOf(email)),
            leaf(compliance, keyUsage = KeyUsage.nonRepudiation, eku = listOf(client, KeyPurposeId.id_kp_serverAuth)),
            leaf(compliance, keyUsage = KeyUsage.nonRepudiation, eku = listOf(email, KeyPurposeId.id_kp_timeStamping)),
            leaf(qcType(1), keyUsage = KeyUsage.nonRepudiation, eku = listOf(client)),
        )
        for (cert in invalid) {
            assertEquals(Profile.UNDETERMINED, EutlClassifier(source(cert)).classify(cert, event).profile)
        }
    }

    @Test
    fun managedDeviceIsPositiveEvidenceButNotAnOverrideOfConflictingListEntries() {
        val managed = info + "QCQSCDManagedOnBehalf"
        val noDevice = info + "QCNoQSCD"
        val random = Random(14_040)
        val plain = leaf(compliance)
        val chip = leaf(compliance, device)
        repeat(64) {
            val cert = if (random.nextBoolean()) plain else chip
            val allowed = random.nextBoolean()
            val denied = random.nextBoolean()
            val values = listOfNotNull(managed.takeIf { allowed }, noDevice.takeIf { denied })
            val entry = period(qualifiers = values.shuffled(random).toSet())
            val result = EutlClassifier(source(cert, history = listOf(entry))).classify(cert, event)
            when {
                denied && allowed -> assertEquals(ServiceStatus.CONFLICT, result.atSigning.status)
                denied -> {
                    assertEquals(DeviceEvidence.EXCLUDED, result.atSigning.device)
                    assertEquals(Profile.SIGNATURE_QC_ONLY, result.profile)
                }
                allowed -> {
                    assertEquals(DeviceEvidence.TRUST_LIST, result.atSigning.device)
                    assertEquals(Profile.QES_CANDIDATE, result.profile)
                }
                cert == chip -> assertEquals(DeviceEvidence.CERTIFICATE, result.atSigning.device)
                else -> assertEquals(Profile.SIGNATURE_QC_ONLY, result.profile)
            }
        }
    }

    @Test
    fun issuerExclusionOverridesTheDeviceClaimAtEitherCheckpointNotTheQualifiedStatus() {
        val cert = leaf(compliance, device)
        val exclusion = setOf(info + "QCNoQSCD")
        for (atSigning in listOf(true, false)) {
            val history = listOf(
                period(until = event, qualifiers = if (atSigning) emptySet() else exclusion),
                period(from = event, qualifiers = if (atSigning) exclusion else emptySet()),
            )
            val assessment = EutlClassifier(source(cert, history = history)).classify(cert, event)
            assertEquals(Profile.SIGNATURE_QC_ONLY, assessment.profile)
            assertEquals(ServiceStatus.GRANTED, assessment.atSigning.status)
            assertEquals(ServiceStatus.GRANTED, assessment.atValidityStart?.status)
        }
    }

    @Test
    fun monetaryLimitIsMetadataNotAReasonToQualifyOrRejectAnOtherwiseQualifiedCertificate() {
        for (currency in listOf(DERPrintableString("EUR"), ASN1Integer(978))) {
            val limit = statement(2, money(currency))
            val cert = leaf(compliance, limit)
            val result = EutlClassifier(source(cert)).classify(cert, event)
            assertEquals(Profile.SIGNATURE_QC_ONLY, result.profile)
            assertEquals(QcLimitValue("EUR", BigInteger.valueOf(150_025), BigInteger.valueOf(-2)), result.claims.limit)
            assertEquals(Purpose.UNKNOWN, read(limit).purpose)
        }
    }

    @Test
    fun monetaryLimitRejectsMalformedAmountsCurrenciesAndTrailingFields() {
        val eur = DERPrintableString("EUR")
        val bad = listOf(
            money(DERPrintableString("EU")), money(DERPrintableString("ZZZ")), money(DERUTF8String("EUR")),
            money(ASN1Integer(0)), money(ASN1Integer(1_000)), money(ASN1Integer(BigInteger.ONE.shiftLeft(40))),
            money(eur, ASN1Integer(-1)), money(eur, eur), money(eur, exponent = eur),
            DERSequence(eur), DERSequence(arrayOf(eur, ASN1Integer(1), ASN1Integer(2), ASN1Integer(3))),
        )
        for (entry in bad) assertEquals(QcIssue.MALFORMED, read(compliance, statement(2, entry)).issue)
        assertEquals(QcIssue.MALFORMED, read(compliance, statement(2)).issue)
    }

    private fun money(
        currency: ASN1Encodable,
        amount: ASN1Encodable = ASN1Integer(150_025),
        exponent: ASN1Encodable = ASN1Integer(-2),
    ) = DERSequence(arrayOf(currency, amount, exponent))

    private fun read(vararg statements: ASN1Encodable) =
        QcStatementReader.read(DEROctetString(DERSequence(statements).encoded).encoded)
}
