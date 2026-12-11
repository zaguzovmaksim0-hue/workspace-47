package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant
import java.util.Locale

internal enum class DiagnosticLocale(val languageTag: String) {
    ES("es"),
    EN("en"),
    RU("ru"),
    ;

    companion object {
        fun fromLocale(locale: Locale?): DiagnosticLocale =
            fromLanguageTag(locale?.language)

        fun fromLanguageTag(languageTag: String?): DiagnosticLocale =
            when (languageTag?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')) {
                "ru" -> RU
                "en" -> EN
                else -> ES
            }
    }
}

internal enum class HealthCheckId {
    CERTIFICATE_READY,
    AFIRMA_HANDLER_READY,
    NOTIFICATIONS_READY,
    SYSTEM_CLOCK_HEALTHY,
}

internal enum class HealthStatus(val severity: Int) {
    GREEN(0),
    AMBER(1),
    RED(2),
}

internal enum class HealthActionType {
    NONE,
    IMPORT_CERTIFICATE,
    RENEW_CERTIFICATE,
    OPEN_AFIRMA_HANDLER_SETTINGS,
    ENABLE_NOTIFICATIONS,
    OPEN_DATE_TIME_SETTINGS,
}

internal sealed interface CertificateHealthInput {
    data object Missing : CertificateHealthInput
    data object Unreadable : CertificateHealthInput
    data class Installed(
        val validFrom: Instant,
        val validUntil: Instant,
        val isUnlocked: Boolean = false,
    ) : CertificateHealthInput
}

internal enum class AfirmaHandlerState {
    REGISTERED_DEFAULT,
    REGISTERED_NON_DEFAULT,
    UNAVAILABLE,
}

internal enum class NotificationHealthState {
    ENABLED,
    CHANNEL_MUTED_OR_LIMITED,
    DISABLED,
}

internal data class SystemClockHealthInput(
    val now: Instant,
    val autoTimeEnabled: Boolean,
    val localClockSkew: Duration? = null,
)

internal data class AppHealthCheckInput(
    val certificate: CertificateHealthInput,
    val afirmaHandler: AfirmaHandlerState,
    val notifications: NotificationHealthState,
    val systemClock: SystemClockHealthInput,
)

internal data class HealthCheckCard(
    val id: HealthCheckId,
    val status: HealthStatus,
    val title: String,
    val summary: String,
    val remediationHint: String,
    val actionType: HealthActionType,
)

internal data class AppHealthCheckReport(
    val overallStatus: HealthStatus,
    val checks: List<HealthCheckCard>,
    val evaluatedAt: Instant,
    val locale: DiagnosticLocale,
) {
    val isReadyForSigning: Boolean
        get() = checks
            .filter { it.id != HealthCheckId.NOTIFICATIONS_READY }
            .none { it.status == HealthStatus.RED }

    fun cardFor(id: HealthCheckId): HealthCheckCard =
        checks.first { it.id == id }
}

/**
 * Pure local 4-check diagnostic evaluator («Connection Doctor»).
 * Performs zero network calls and inspects only local device/app state snapshots.
 */
internal object AppHealthCheckEngine {
    private const val EXPIRY_WARNING_DAYS: Long = 30L
    private const val MAX_TOLERATED_CLOCK_SKEW_MINUTES: Long = 5L
    val EXPIRY_WARNING_WINDOW: Duration = Duration.ofDays(EXPIRY_WARNING_DAYS)
    val MAX_TOLERATED_CLOCK_SKEW: Duration = Duration.ofMinutes(MAX_TOLERATED_CLOCK_SKEW_MINUTES)
    val MIN_PLAUSIBLE_INSTANT: Instant = Instant.parse("2024-01-01T00:00:00Z")
    val MAX_PLAUSIBLE_INSTANT: Instant = Instant.parse("2100-01-01T00:00:00Z")

    fun evaluate(
        input: AppHealthCheckInput,
        locale: Locale? = null,
    ): AppHealthCheckReport = evaluate(input, DiagnosticLocale.fromLocale(locale))

    fun evaluate(
        input: AppHealthCheckInput,
        locale: DiagnosticLocale,
    ): AppHealthCheckReport {
        val now = input.systemClock.now
        val cards = listOf(
            evaluateCertificateCard(input.certificate, now, locale),
            evaluateAfirmaHandlerCard(input.afirmaHandler, locale),
            evaluateNotificationsCard(input.notifications, locale),
            evaluateSystemClockCard(input.systemClock, locale),
        )
        val overall = cards.maxBy { it.status.severity }.status
        return AppHealthCheckReport(
            overallStatus = overall,
            checks = cards,
            evaluatedAt = now,
            locale = locale,
        )
    }
}
