package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppHealthCheckEngineTest {
    private val now = Instant.parse("2026-12-11T12:00:00Z")
    private val validFrom = Instant.parse("2025-01-01T00:00:00Z")
    private val validUntilHealthy = Instant.parse("2028-01-01T00:00:00Z")

    private fun healthyInput(
        certificate: CertificateHealthInput = CertificateHealthInput.Installed(
            validFrom = validFrom,
            validUntil = validUntilHealthy,
            isUnlocked = false,
        ),
        afirmaHandler: AfirmaHandlerState = AfirmaHandlerState.REGISTERED_DEFAULT,
        notifications: NotificationHealthState = NotificationHealthState.ENABLED,
        systemClock: SystemClockHealthInput = SystemClockHealthInput(
            now = now,
            autoTimeEnabled = true,
            localClockSkew = null,
        ),
    ): AppHealthCheckInput = AppHealthCheckInput(
        certificate = certificate,
        afirmaHandler = afirmaHandler,
        notifications = notifications,
        systemClock = systemClock,
    )

    @Test
    fun allHealthyInputsProduceFourGreenCardsInDeterministicOrder() {
        val report = AppHealthCheckEngine.evaluate(healthyInput(), DiagnosticLocale.ES)

        assertEquals(HealthStatus.GREEN, report.overallStatus)
        assertTrue(report.isReadyForSigning)
        assertEquals(now, report.evaluatedAt)
        assertEquals(DiagnosticLocale.ES, report.locale)
        assertEquals(
            listOf(
                HealthCheckId.CERTIFICATE_READY,
                HealthCheckId.AFIRMA_HANDLER_READY,
                HealthCheckId.NOTIFICATIONS_READY,
                HealthCheckId.SYSTEM_CLOCK_HEALTHY,
            ),
            report.checks.map { it.id },
        )
        assertTrue(report.checks.all { it.status == HealthStatus.GREEN })
        assertTrue(report.checks.all { it.actionType == HealthActionType.NONE })
    }

    @Test
    fun unlockedCertificateRemainsGreenWithDistinctSummary() {
        val locked = AppHealthCheckEngine.evaluate(
            healthyInput(CertificateHealthInput.Installed(validFrom, validUntilHealthy, isUnlocked = false)),
            DiagnosticLocale.EN,
        ).cardFor(HealthCheckId.CERTIFICATE_READY)
        val unlocked = AppHealthCheckEngine.evaluate(
            healthyInput(CertificateHealthInput.Installed(validFrom, validUntilHealthy, isUnlocked = true)),
            DiagnosticLocale.EN,
        ).cardFor(HealthCheckId.CERTIFICATE_READY)

        assertEquals(HealthStatus.GREEN, locked.status)
        assertEquals(HealthStatus.GREEN, unlocked.status)
        assertNotEquals(locked.summary, unlocked.summary)
    }

    @Test
    fun missingAndUnreadableCertificatesAreRedAndBlockSigning() {
        listOf(CertificateHealthInput.Missing, CertificateHealthInput.Unreadable).forEach { certInput ->
            val report = AppHealthCheckEngine.evaluate(healthyInput(certificate = certInput), DiagnosticLocale.EN)
            val card = report.cardFor(HealthCheckId.CERTIFICATE_READY)

            assertEquals(HealthStatus.RED, card.status)
            assertEquals(HealthActionType.IMPORT_CERTIFICATE, card.actionType)
            assertEquals(HealthStatus.RED, report.overallStatus)
            assertFalse(report.isReadyForSigning)
        }
    }

    @Test
    fun certificateWithInvertedValidityWindowIsRed() {
        val report = AppHealthCheckEngine.evaluate(
            healthyInput(
                certificate = CertificateHealthInput.Installed(
                    validFrom = Instant.parse("2027-01-01T00:00:00Z"),
                    validUntil = Instant.parse("2026-01-01T00:00:00Z"),
                ),
            ),
            DiagnosticLocale.RU,
        )
        val card = report.cardFor(HealthCheckId.CERTIFICATE_READY)

        assertEquals(HealthStatus.RED, card.status)
        assertEquals(HealthActionType.IMPORT_CERTIFICATE, card.actionType)
        assertFalse(report.isReadyForSigning)
    }

    @Test
    fun expiredCertificateAtExactBoundaryAndAfterIsRedWithRenewAction() {
        listOf(now, now.minusSeconds(1)).forEach { expiredAt ->
            val report = AppHealthCheckEngine.evaluate(
                healthyInput(certificate = CertificateHealthInput.Installed(validFrom, expiredAt)),
                DiagnosticLocale.ES,
            )
            val card = report.cardFor(HealthCheckId.CERTIFICATE_READY)

            assertEquals(HealthStatus.RED, card.status)
            assertEquals(HealthActionType.RENEW_CERTIFICATE, card.actionType)
            assertFalse(report.isReadyForSigning)
        }
    }

    @Test
    fun certificateExpiringWithinThirtyDaysIsAmberAndThirtyDaysPlusOneSecondIsGreen() {
        val atBoundary = AppHealthCheckEngine.evaluate(
            healthyInput(
                certificate = CertificateHealthInput.Installed(
                    validFrom = validFrom,
                    validUntil = now.plus(Duration.ofDays(30)),
                ),
            ),
            DiagnosticLocale.EN,
        )
        assertEquals(HealthStatus.AMBER, atBoundary.cardFor(HealthCheckId.CERTIFICATE_READY).status)
        assertEquals(HealthActionType.RENEW_CERTIFICATE, atBoundary.cardFor(HealthCheckId.CERTIFICATE_READY).actionType)
        assertEquals(HealthStatus.AMBER, atBoundary.overallStatus)
        assertTrue(atBoundary.isReadyForSigning)

        val justOutside = AppHealthCheckEngine.evaluate(
            healthyInput(
                certificate = CertificateHealthInput.Installed(
                    validFrom = validFrom,
                    validUntil = now.plus(Duration.ofDays(30)).plusSeconds(1),
                ),
            ),
            DiagnosticLocale.EN,
        )
        assertEquals(HealthStatus.GREEN, justOutside.cardFor(HealthCheckId.CERTIFICATE_READY).status)
        assertEquals(HealthActionType.NONE, justOutside.cardFor(HealthCheckId.CERTIFICATE_READY).actionType)
        assertEquals(HealthStatus.GREEN, justOutside.overallStatus)
    }

    @Test
    fun notYetValidCertificateIsAmberWithDateTimeAction() {
        val report = AppHealthCheckEngine.evaluate(
            healthyInput(
                certificate = CertificateHealthInput.Installed(
                    validFrom = now.plusSeconds(60),
                    validUntil = validUntilHealthy,
                ),
            ),
            DiagnosticLocale.RU,
        )
        val card = report.cardFor(HealthCheckId.CERTIFICATE_READY)

        assertEquals(HealthStatus.AMBER, card.status)
        assertEquals(HealthActionType.OPEN_DATE_TIME_SETTINGS, card.actionType)
        assertEquals(HealthStatus.AMBER, report.overallStatus)
        assertTrue(report.isReadyForSigning)
    }

    @Test
    fun afirmaHandlerStatesMapToGreenAmberAndRed() {
        val nonDefault = AppHealthCheckEngine.evaluate(
            healthyInput(afirmaHandler = AfirmaHandlerState.REGISTERED_NON_DEFAULT),
            DiagnosticLocale.ES,
        )
        assertEquals(HealthStatus.AMBER, nonDefault.cardFor(HealthCheckId.AFIRMA_HANDLER_READY).status)
        assertEquals(
            HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
            nonDefault.cardFor(HealthCheckId.AFIRMA_HANDLER_READY).actionType,
        )
        assertEquals(HealthStatus.AMBER, nonDefault.overallStatus)
        assertTrue(nonDefault.isReadyForSigning)

        val unavailable = AppHealthCheckEngine.evaluate(
            healthyInput(afirmaHandler = AfirmaHandlerState.UNAVAILABLE),
            DiagnosticLocale.ES,
        )
        assertEquals(HealthStatus.RED, unavailable.cardFor(HealthCheckId.AFIRMA_HANDLER_READY).status)
        assertEquals(
            HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
            unavailable.cardFor(HealthCheckId.AFIRMA_HANDLER_READY).actionType,
        )
        assertEquals(HealthStatus.RED, unavailable.overallStatus)
        assertFalse(unavailable.isReadyForSigning)
    }

    @Test
    fun notificationsDisabledIsRedOnCardButDoesNotBlockSigningReadiness() {
        val muted = AppHealthCheckEngine.evaluate(
            healthyInput(notifications = NotificationHealthState.CHANNEL_MUTED_OR_LIMITED),
            DiagnosticLocale.EN,
        )
        assertEquals(HealthStatus.AMBER, muted.cardFor(HealthCheckId.NOTIFICATIONS_READY).status)
        assertEquals(HealthActionType.ENABLE_NOTIFICATIONS, muted.cardFor(HealthCheckId.NOTIFICATIONS_READY).actionType)
        assertEquals(HealthStatus.AMBER, muted.overallStatus)
        assertTrue(muted.isReadyForSigning)

        val disabled = AppHealthCheckEngine.evaluate(
            healthyInput(notifications = NotificationHealthState.DISABLED),
            DiagnosticLocale.EN,
        )
        assertEquals(HealthStatus.RED, disabled.cardFor(HealthCheckId.NOTIFICATIONS_READY).status)
        assertEquals(HealthActionType.ENABLE_NOTIFICATIONS, disabled.cardFor(HealthCheckId.NOTIFICATIONS_READY).actionType)
        assertEquals(HealthStatus.RED, disabled.overallStatus)
        assertTrue(disabled.isReadyForSigning)
    }

    @Test
    fun systemClockEvaluatesAutoTimePlausibilityAndSkewBoundaries() {
        val manualClock = AppHealthCheckEngine.evaluate(
            healthyInput(systemClock = SystemClockHealthInput(now = now, autoTimeEnabled = false)),
            DiagnosticLocale.RU,
        )
        assertEquals(HealthStatus.AMBER, manualClock.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).status)
        assertEquals(HealthActionType.OPEN_DATE_TIME_SETTINGS, manualClock.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).actionType)
        assertTrue(manualClock.isReadyForSigning)

        val toleratedSkew = AppHealthCheckEngine.evaluate(
            healthyInput(
                systemClock = SystemClockHealthInput(
                    now = now,
                    autoTimeEnabled = true,
                    localClockSkew = Duration.ofMinutes(5),
                ),
            ),
            DiagnosticLocale.RU,
        )
        assertEquals(HealthStatus.GREEN, toleratedSkew.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).status)

        val negativeExcessiveSkew = AppHealthCheckEngine.evaluate(
            healthyInput(
                systemClock = SystemClockHealthInput(
                    now = now,
                    autoTimeEnabled = true,
                    localClockSkew = Duration.ofMinutes(-5).minusSeconds(1),
                ),
            ),
            DiagnosticLocale.RU,
        )
        assertEquals(HealthStatus.RED, negativeExcessiveSkew.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).status)
        assertEquals(
            HealthActionType.OPEN_DATE_TIME_SETTINGS,
            negativeExcessiveSkew.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).actionType,
        )
        assertFalse(negativeExcessiveSkew.isReadyForSigning)

        val epochRollback = AppHealthCheckEngine.evaluate(
            healthyInput(
                systemClock = SystemClockHealthInput(
                    now = Instant.parse("2020-01-01T00:00:00Z"),
                    autoTimeEnabled = true,
                ),
            ),
            DiagnosticLocale.ES,
        )
        assertEquals(HealthStatus.RED, epochRollback.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).status)
        assertFalse(epochRollback.isReadyForSigning)

        val farFuture = AppHealthCheckEngine.evaluate(
            healthyInput(
                systemClock = SystemClockHealthInput(
                    now = Instant.parse("2105-01-01T00:00:00Z"),
                    autoTimeEnabled = true,
                ),
            ),
            DiagnosticLocale.ES,
        )
        assertEquals(HealthStatus.RED, farFuture.cardFor(HealthCheckId.SYSTEM_CLOCK_HEALTHY).status)
        assertFalse(farFuture.isReadyForSigning)
    }

    @Test
    fun overallStatusPicksHighestSeverityAcrossMixedCards() {
        val mixedRedAndAmber = AppHealthCheckEngine.evaluate(
            healthyInput(
                certificate = CertificateHealthInput.Missing,
                afirmaHandler = AfirmaHandlerState.REGISTERED_NON_DEFAULT,
                notifications = NotificationHealthState.CHANNEL_MUTED_OR_LIMITED,
                systemClock = SystemClockHealthInput(now = now, autoTimeEnabled = false),
            ),
            DiagnosticLocale.ES,
        )
        assertEquals(HealthStatus.RED, mixedRedAndAmber.overallStatus)
        assertFalse(mixedRedAndAmber.isReadyForSigning)
    }

    @Test
    fun localizationProducesDistinctHumanFriendlyEsEnRuCardsAndFallsBackToSpanish() {
        val brokenInput = healthyInput(
            certificate = CertificateHealthInput.Missing,
            afirmaHandler = AfirmaHandlerState.UNAVAILABLE,
            notifications = NotificationHealthState.DISABLED,
            systemClock = SystemClockHealthInput(now = now, autoTimeEnabled = false),
        )
        val es = AppHealthCheckEngine.evaluate(brokenInput, Locale.forLanguageTag("es-ES"))
        val en = AppHealthCheckEngine.evaluate(brokenInput, Locale.forLanguageTag("en-US"))
        val ru = AppHealthCheckEngine.evaluate(brokenInput, Locale.forLanguageTag("ru-RU"))
        val fallback = AppHealthCheckEngine.evaluate(brokenInput, Locale.forLanguageTag("fr-FR"))
        val nullFallback = AppHealthCheckEngine.evaluate(brokenInput, null)

        assertEquals(DiagnosticLocale.ES, es.locale)
        assertEquals(DiagnosticLocale.EN, en.locale)
        assertEquals(DiagnosticLocale.RU, ru.locale)
        assertEquals(DiagnosticLocale.ES, fallback.locale)
        assertEquals(DiagnosticLocale.ES, nullFallback.locale)
        assertEquals(es.checks, fallback.checks)

        HealthCheckId.entries.forEach { id ->
            val esCard = es.cardFor(id)
            val enCard = en.cardFor(id)
            val ruCard = ru.cardFor(id)
            assertTrue(esCard.title.isNotBlank() && esCard.summary.isNotBlank() && esCard.remediationHint.isNotBlank())
            assertTrue(enCard.title.isNotBlank() && enCard.summary.isNotBlank() && enCard.remediationHint.isNotBlank())
            assertTrue(ruCard.title.isNotBlank() && ruCard.summary.isNotBlank() && ruCard.remediationHint.isNotBlank())
            assertNotEquals(esCard.remediationHint, enCard.remediationHint)
            assertNotEquals(enCard.remediationHint, ruCard.remediationHint)
            assertNotEquals(esCard.remediationHint, ruCard.remediationHint)
        }
    }
}
