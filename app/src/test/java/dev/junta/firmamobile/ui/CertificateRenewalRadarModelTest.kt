package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowStatus
import dev.junta.firmamobile.certificate.radar.RecognizedCertificateIssuer
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateRenewalRadarModelTest {
    private val now = Instant.parse("2026-05-01T12:00:00Z")
    private val snapshot = CertificateClockSnapshot(now, ZoneOffset.UTC)
    private val esLocale = Locale("es", "ES")
    private val enLocale = Locale.US
    private val ruLocale = Locale("ru", "RU")

    @Test
    fun fnmtCitizenProfileIsEligibleAndShowsPersonaFisicaGuidanceWithHeuristicClarification() {
        val citizenIssuers = listOf(
            "CN=AC FNMT Usuarios, OU=Ceres, O=FNMT-RCM, C=ES",
            "CN=FNMT Clase 2 CA, OU=FNMT Clase 2 CA, O=FNMT, C=ES",
            "CN=AC Persona Física, O=Fábrica Nacional de Moneda y Timbre, C=ES",
        )

        for (issuer in citizenIssuers) {
            val openRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, daysOffset = 30),
                snapshot = snapshot,
            )
            assertEquals(RecognizedCertificateIssuer.FNMT_RCM, openRadar.recognizedIssuer)
            assertTrue("Expected citizen profile for $issuer", openRadar.isApplicableFnmtCitizenProfile)
            assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, openRadar.assessment.status)

            val esCopy = checkNotNull(formatRenewalRadarCopy(openRadar, esLocale))
            assertTrue(esCopy.contains("Persona Física"))
            assertTrue(esCopy.contains("60 días"))
            assertTrue(esCopy.contains("heurística", ignoreCase = true))
            assertTrue(esCopy.contains("no confianza criptográfica", ignoreCase = true))

            val enCopy = checkNotNull(formatRenewalRadarCopy(openRadar, enLocale))
            assertTrue(enCopy.contains("Persona Física"))
            assertTrue(enCopy.contains("60-day"))
            assertTrue(enCopy.contains("heuristic", ignoreCase = true))
            assertTrue(enCopy.contains("not cryptographic trust", ignoreCase = true))

            val ruCopy = checkNotNull(formatRenewalRadarCopy(openRadar, ruLocale))
            assertTrue(ruCopy.contains("FNMT"))
            assertTrue(ruCopy.contains("60 дн."))
            assertTrue(ruCopy.contains("эвристик", ignoreCase = true))

            val expiredRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, daysOffset = -2),
                snapshot = snapshot,
            )
            assertTrue(expiredRadar.isApplicableFnmtCitizenProfile)
            val expiredEn = checkNotNull(formatRenewalRadarCopy(expiredRadar, enLocale))
            assertTrue(expiredEn.contains("Persona Física"))
            assertTrue(expiredEn.contains("video ID"))
            assertTrue(expiredEn.contains("not cryptographic trust", ignoreCase = true))

            val healthyRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, daysOffset = 120),
                snapshot = snapshot,
            )
            assertNull(formatRenewalRadarCopy(healthyRadar, esLocale))
        }
    }

    @Test
    fun fnmtRepresentativeLegalEntityAndIndeterminateProfilesShowNeutralGuidanceOnly() {
        val nonCitizenCases = listOf(
            "CN=AC Representación, OU=Ceres, O=FNMT-RCM, C=ES" to "Ana López",
            "CN=AC FNMT Representante de Persona Jurídica, O=FNMT-RCM, C=ES" to "Ana López",
            "CN=AC FNMT Persona Jurídica, O=FNMT-RCM, C=ES" to "ACME S.L.",
            "O=FNMT-RCM, C=ES" to "Ana López",
            "CN=AC FNMT Usuarios, O=FNMT-RCM, C=ES" to "Ana López (Representante Persona Jurídica)",
        )

        for ((issuer, owner) in nonCitizenCases) {
            val openRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, ownerName = owner, daysOffset = 30),
                snapshot = snapshot,
            )
            assertEquals(RecognizedCertificateIssuer.FNMT_RCM, openRadar.recognizedIssuer)
            assertFalse(
                "Must exclude non-citizen FNMT profile ($issuer / $owner)",
                openRadar.isApplicableFnmtCitizenProfile,
            )

            val esCopy = checkNotNull(formatRenewalRadarCopy(openRadar, esLocale))
            assertFalse("Must not claim Persona Física for $issuer", esCopy.contains("Persona Física"))
            assertFalse("Must not claim 60-day FNMT window for $issuer", esCopy.contains("60 días"))
            assertTrue(esCopy.contains("autoridad emisora", ignoreCase = true))
            assertTrue(esCopy.contains("heurístico", ignoreCase = true))
            assertTrue(esCopy.contains("no confianza criptográfica", ignoreCase = true))

            val enCopy = checkNotNull(formatRenewalRadarCopy(openRadar, enLocale))
            assertFalse(enCopy.contains("Persona Física"))
            assertFalse(enCopy.contains("60-day"))
            assertTrue(enCopy.contains("issuing authority", ignoreCase = true))
            assertTrue(enCopy.contains("heuristic", ignoreCase = true))
            assertTrue(enCopy.contains("not cryptographic trust", ignoreCase = true))

            val expiredRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, ownerName = owner, daysOffset = -3),
                snapshot = snapshot,
            )
            val expiredEn = checkNotNull(formatRenewalRadarCopy(expiredRadar, enLocale))
            assertFalse(expiredEn.contains("Persona Física"))
            assertFalse(expiredEn.contains("video ID"))
            assertFalse(expiredEn.contains("DNIe"))
            assertTrue(expiredEn.contains("issuing authority", ignoreCase = true))
            assertTrue(expiredEn.contains("not cryptographic trust", ignoreCase = true))
        }
    }

    @Test
    fun unknownAndNonFnmtIssuersAreExcludedFromFnmtCitizenGuidanceAndShowNeutralCheck() {
        val otherIssuers = listOf(
            "CN=AC DNIE 004, O=Dirección General de la Policía, C=ES" to RecognizedCertificateIssuer.DNIE,
            "CN=ACCVCA-120, O=ACCV, C=ES" to RecognizedCertificateIssuer.ACCV,
            "CN=Example Private CA, O=Unknown Corp, C=US" to RecognizedCertificateIssuer.UNKNOWN,
        )

        for ((issuer, expectedIssuer) in otherIssuers) {
            val radar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, daysOffset = 20),
                snapshot = snapshot,
            )
            assertEquals(expectedIssuer, radar.recognizedIssuer)
            assertFalse(radar.isApplicableFnmtCitizenProfile)

            val enCopy = checkNotNull(formatRenewalRadarCopy(radar, enLocale))
            assertFalse(enCopy.contains("FNMT"))
            assertFalse(enCopy.contains("Persona Física"))
            assertFalse(enCopy.contains("60-day"))
            assertTrue(enCopy.contains("issuing authority", ignoreCase = true))
            assertTrue(enCopy.contains("heuristic", ignoreCase = true))
            assertTrue(enCopy.contains("not cryptographic trust", ignoreCase = true))

            val healthyRadar = evaluateCertificateRenewalRadar(
                summary = summary(issuerName = issuer, daysOffset = 100),
                snapshot = snapshot,
            )
            assertNull(formatRenewalRadarCopy(healthyRadar, enLocale))
        }
    }

    private fun summary(
        issuerName: String,
        ownerName: String = "Ana López",
        daysOffset: Long,
    ): CertificateSummary = CertificateSummary(
        ownerName = ownerName,
        issuerName = issuerName,
        validFrom = now.minusSeconds(86_400L * 365),
        validUntil = now.plusSeconds(86_400L * daysOffset),
    )
}
