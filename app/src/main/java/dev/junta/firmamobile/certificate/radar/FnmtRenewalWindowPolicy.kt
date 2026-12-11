package dev.junta.firmamobile.certificate.radar

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * FNMT-RCM citizen certificate renewal advisory status.
 *
 * Actual expiration is determined strictly by `Instant` comparison (`now.isAfter(notAfter)`, as
 * X.509 `notAfter` is inclusive). The 60-day renewal window is evaluated separately as a
 * calendar-day advisory in `Europe/Madrid`. Actual online renewal eligibility depends on FNMT-RCM
 * rules and certificate profile; once expired, re-issuance alternatives such as video
 * identification, DNIe, or an in-person accreditation office may apply.
 */
enum class FnmtRenewalWindowStatus {
    /** Certificate is valid and more than 60 calendar days remain before expiration. */
    HEALTHY,

    /**
     * Certificate is still valid (`!now.isAfter(notAfter)`) and within the 60-day calendar
     * advisory window (`0..60` calendar days remaining in `Europe/Madrid`, including same-day
     * prior to or equal to `notAfter`). Online renewal eligibility depends on FNMT-RCM rules.
     */
    ONLINE_RENEWAL_OPEN,

    /**
     * Certificate has expired (`now.isAfter(notAfter)`): FNMT online renewal is closed.
     * Re-issuance depends on FNMT-RCM rules (e.g., video identification, DNIe, or an in-person
     * accreditation office).
     */
    EXPIRED_ONLINE_RENEWAL_CLOSED,
}

private const val TAX_WINDOW_START_DAY = 1
private const val TAX_QUARTERLY_END_DAY = 20
private const val TAX_JANUARY_END_DAY = 30

/**
 * Approximate seasonal Spanish AEAT tax campaign indicators during which an expired or expiring
 * certificate creates elevated operational risk for autónomos and citizens.
 *
 * These ranges are advisory indicators only — NOT official statutory filing deadlines. Official
 * deadlines vary by tax form (for example, in January some quarterly withholding forms close
 * earlier around mid-January while VAT and annual summary filings extend toward month-end), shift
 * for weekends and public holidays, and direct-debit (domiciliation) cutoffs fall earlier.
 */
enum class SpanishTaxQuarterWindow(
    val month: Month,
    val startDay: Int,
    val endDay: Int,
) {
    /** Approximate January AEAT campaign indicator (Jan 1–30); form and domiciliation dates vary. */
    Q4_ANNUAL(Month.JANUARY, TAX_WINDOW_START_DAY, TAX_JANUARY_END_DAY),

    /** Approximate April (Q1) AEAT campaign indicator (Apr 1–20); weekends/holidays/domiciliation vary. */
    Q1(Month.APRIL, TAX_WINDOW_START_DAY, TAX_QUARTERLY_END_DAY),

    /** Approximate July (Q2) AEAT campaign indicator (Jul 1–20); weekends/holidays/domiciliation vary. */
    Q2(Month.JULY, TAX_WINDOW_START_DAY, TAX_QUARTERLY_END_DAY),

    /** Approximate October (Q3) AEAT campaign indicator (Oct 1–20); weekends/holidays/domiciliation vary. */
    Q3(Month.OCTOBER, TAX_WINDOW_START_DAY, TAX_QUARTERLY_END_DAY),
    ;

    /** Always `true`: these seasonal ranges are approximate indicators, not statutory deadlines. */
    val isApproximateIndicator: Boolean
        get() = true

    fun startDate(year: Int): LocalDate = LocalDate.of(year, month, startDay)

    fun endDate(year: Int): LocalDate = LocalDate.of(year, month, endDay)

    fun contains(date: LocalDate): Boolean =
        date.month == month && date.dayOfMonth in startDay..endDay
}

/**
 * Result of evaluating a certificate's expiration timestamp against the FNMT 60-day renewal
 * advisory window and approximate seasonal Spanish AEAT tax campaign indicators.
 */
data class FnmtRenewalAssessment(
    val status: FnmtRenewalWindowStatus,
    val isExpired: Boolean,
    val daysRemaining: Long,
    val expiryDate: LocalDate,
    val renewalOpensOn: LocalDate,
    val overlapsTaxWindow: Boolean,
    val overlappingTaxWindows: List<SpanishTaxQuarterWindow>,
    val renewalUrl: String? = null,
) {
    /** True when the certificate is not yet expired and falls inside the 60-day advisory window. */
    val isOnlineRenewalAvailable: Boolean
        get() = !isExpired && status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN

    val isUrgent: Boolean
        get() = isOnlineRenewalAvailable &&
            daysRemaining <= FnmtRenewalWindowPolicy.URGENT_THRESHOLD_DAYS
}

/**
 * Pure Kotlin policy for FNMT-RCM 60-day renewal advisory detection and approximate seasonal
 * Spanish AEAT tax campaign overlap flagging.
 *
 * Expiration is checked strictly via `Instant` comparison (`now.isAfter(notAfter)`, inclusive of
 * `notAfter`), while the 60-day renewal advisory uses calendar days in `Europe/Madrid`.
 */
object FnmtRenewalWindowPolicy {
    const val ONLINE_RENEWAL_WINDOW_DAYS: Long = 60L
    const val URGENT_THRESHOLD_DAYS: Long = 7L
    const val OFFICIAL_FNMT_RENEWAL_URL: String =
        "https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar"
    const val TAX_CAMPAIGN_ADVISORY_DISCLAIMER: String =
        "Approximate seasonal AEAT tax campaign indicator only; not an official statutory " +
            "deadline. Actual dates vary by tax form, weekends, holidays, and domiciliation."

    val SPAIN_ZONE_ID: ZoneId = ZoneId.of("Europe/Madrid")

    /**
     * Evaluates X.509 expiration and the FNMT 60-day calendar-day renewal advisory for [notAfter].
     *
     * Expiration is determined strictly by `now.isAfter(notAfter)` (X.509 `notAfter` is inclusive).
     * Signed calendar days remaining are computed separately in [zoneId] (default `Europe/Madrid`):
     * - `now.isAfter(notAfter)` -> [FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED]
     * - `!now.isAfter(notAfter)` and `daysRemaining <= 60` (including same-day `0`) ->
     *   [FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN]
     * - `!now.isAfter(notAfter)` and `daysRemaining > 60` -> [FnmtRenewalWindowStatus.HEALTHY]
     */
    fun evaluate(
        notAfter: Instant,
        now: Instant,
        zoneId: ZoneId = SPAIN_ZONE_ID,
    ): FnmtRenewalAssessment {
        val isExpired = now.isAfter(notAfter)
        val nowDate = now.localDateBounded(zoneId)
        val expiryDate = notAfter.localDateBounded(zoneId)
        val rawDaysRemaining = daysRemaining(notAfter = notAfter, now = now, zoneId = zoneId)

        val status = when {
            isExpired -> FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED
            rawDaysRemaining <= ONLINE_RENEWAL_WINDOW_DAYS -> FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN
            else -> FnmtRenewalWindowStatus.HEALTHY
        }

        val effectiveDaysRemaining = if (isExpired && rawDaysRemaining > 0L) {
            0L
        } else {
            rawDaysRemaining
        }

        val overlappingTaxWindows = findOverlappingTaxWindows(
            status = status,
            nowDate = nowDate,
            expiryDate = expiryDate,
        )

        val renewalOpensOn = try {
            expiryDate.minusDays(ONLINE_RENEWAL_WINDOW_DAYS)
        } catch (_: DateTimeException) {
            LocalDate.MIN
        }

        val renewalUrl = OFFICIAL_FNMT_RENEWAL_URL.takeIf {
            status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN
        }

        return FnmtRenewalAssessment(
            status = status,
            isExpired = isExpired,
            daysRemaining = effectiveDaysRemaining,
            expiryDate = expiryDate,
            renewalOpensOn = renewalOpensOn,
            overlapsTaxWindow = overlappingTaxWindows.isNotEmpty(),
            overlappingTaxWindows = overlappingTaxWindows,
            renewalUrl = renewalUrl,
        )
    }

    /**
     * Computes exact signed calendar days between [now] and [notAfter] in [zoneId].
     * Positive means [notAfter] is on a future calendar day; `0` means same calendar day;
     * negative means [notAfter] was on a past calendar day.
     */
    fun daysRemaining(
        notAfter: Instant,
        now: Instant,
        zoneId: ZoneId = SPAIN_ZONE_ID,
    ): Long = ChronoUnit.DAYS.between(
        now.localDateBounded(zoneId),
        notAfter.localDateBounded(zoneId),
    )

    /**
     * Returns the approximate [SpanishTaxQuarterWindow] containing [date], or `null` if [date]
     * falls outside all four seasonal AEAT campaign indicators.
     */
    fun taxWindowForDate(date: LocalDate): SpanishTaxQuarterWindow? =
        SpanishTaxQuarterWindow.entries.firstOrNull { it.contains(date) }

    /**
     * Returns all distinct approximate [SpanishTaxQuarterWindow] indicators that overlap the
     * closed date range `[startDate, endDate]`.
     */
    fun overlappingTaxWindowsInRange(
        startDate: LocalDate,
        endDate: LocalDate,
    ): List<SpanishTaxQuarterWindow> = when {
        endDate.isBefore(startDate) -> emptyList()
        endDate.year.toLong() - startDate.year.toLong() >= 2L -> SpanishTaxQuarterWindow.entries.toList()
        else -> collectOverlappingWindowsInYears(startDate, endDate)
    }

    private fun collectOverlappingWindowsInYears(
        startDate: LocalDate,
        endDate: LocalDate,
    ): List<SpanishTaxQuarterWindow> {
        val matched = linkedSetOf<SpanishTaxQuarterWindow>()
        for (year in startDate.year..endDate.year) {
            SpanishTaxQuarterWindow.entries
                .filter { window ->
                    !window.endDate(year).isBefore(startDate) && !window.startDate(year).isAfter(endDate)
                }
                .forEach(matched::add)
        }
        return matched.toList()
    }

    private fun findOverlappingTaxWindows(
        status: FnmtRenewalWindowStatus,
        nowDate: LocalDate,
        expiryDate: LocalDate,
    ): List<SpanishTaxQuarterWindow> = when (status) {
        FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN ->
            overlappingTaxWindowsInRange(startDate = nowDate, endDate = expiryDate)
        FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED ->
            listOfNotNull(taxWindowForDate(nowDate), taxWindowForDate(expiryDate)).distinct()
        FnmtRenewalWindowStatus.HEALTHY ->
            listOfNotNull(taxWindowForDate(expiryDate))
    }

    private fun Instant.localDateBounded(zone: ZoneId): LocalDate = try {
        atZone(zone).toLocalDate()
    } catch (_: DateTimeException) {
        if (isBefore(Instant.EPOCH)) LocalDate.MIN else LocalDate.MAX
    }
}
