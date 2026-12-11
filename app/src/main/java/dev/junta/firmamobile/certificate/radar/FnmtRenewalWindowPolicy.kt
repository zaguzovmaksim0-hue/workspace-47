package dev.junta.firmamobile.certificate.radar

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * FNMT online renewal status derived from exact calendar days remaining until [notAfter].
 *
 * FNMT-RCM allows online renewal of citizen software certificates only during the final 60 days
 * prior to expiration (`1..60` days remaining). Once expired (`<= 0` days), online renewal is no
 * longer available and an in-person accreditation visit is required.
 */
enum class FnmtRenewalWindowStatus {
    /** More than 60 calendar days remain before expiration. */
    HEALTHY,

    /** Between 1 and 60 calendar days remain: FNMT online renewal is open. */
    ONLINE_RENEWAL_OPEN,

    /** Zero or negative calendar days remain (or `now > notAfter`): office visit required. */
    EXPIRED_OFFICE_VISIT_REQUIRED,
}

/**
 * Spanish AEAT quarterly tax filing windows during which an expired or expiring certificate
 * creates high operational risk for autónomos and citizens.
 */
enum class SpanishTaxQuarterWindow(
    val month: Month,
    val startDay: Int,
    val endDay: Int,
) {
    /** Q4 & annual summary campaign (Modelos 303/130/111/115/390/190): Jan 1–30. */
    Q4_ANNUAL(Month.JANUARY, WINDOW_START_DAY, ANNUAL_END_DAY),

    /** Q1 quarterly filing window: Apr 1–20. */
    Q1(Month.APRIL, WINDOW_START_DAY, QUARTERLY_END_DAY),

    /** Q2 quarterly filing window: Jul 1–20. */
    Q2(Month.JULY, WINDOW_START_DAY, QUARTERLY_END_DAY),

    /** Q3 quarterly filing window: Oct 1–20. */
    Q3(Month.OCTOBER, WINDOW_START_DAY, QUARTERLY_END_DAY);

    companion object {
        private const val WINDOW_START_DAY = 1
        private const val QUARTERLY_END_DAY = 20
        private const val ANNUAL_END_DAY = 30
    }

    fun startDate(year: Int): LocalDate = LocalDate.of(year, month, startDay)

    fun endDate(year: Int): LocalDate = LocalDate.of(year, month, endDay)

    fun contains(date: LocalDate): Boolean =
        date.month == month && date.dayOfMonth in startDay..endDay
}

/**
 * Result of evaluating a certificate's expiration timestamp against the FNMT 60-day online renewal
 * policy and Spanish quarterly tax filing windows.
 */
data class FnmtRenewalAssessment(
    val status: FnmtRenewalWindowStatus,
    val daysRemaining: Long,
    val expiryDate: LocalDate,
    val renewalOpensOn: LocalDate,
    val overlapsTaxWindow: Boolean,
    val overlappingTaxWindows: List<SpanishTaxQuarterWindow>,
    val renewalUrl: String = FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL,
) {
    val isOnlineRenewalAvailable: Boolean
        get() = status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN

    val isUrgent: Boolean
        get() = status == FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN &&
            daysRemaining <= FnmtRenewalWindowPolicy.URGENT_THRESHOLD_DAYS
}

/**
 * Pure Kotlin policy for FNMT-RCM 60-day online renewal detection and Spanish quarterly tax window
 * overlap flagging. Complements `CertificateExpirationPolicy` without altering existing reminder
 * or presentation behavior.
 */
object FnmtRenewalWindowPolicy {
    const val ONLINE_RENEWAL_WINDOW_DAYS: Long = 60L
    const val URGENT_THRESHOLD_DAYS: Long = 7L
    const val OFFICIAL_FNMT_RENEWAL_URL: String =
        "https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar"

    val SPAIN_ZONE_ID: ZoneId = ZoneId.of("Europe/Madrid")

    /**
     * Evaluates the FNMT 60-day online renewal window for a certificate expiring at [notAfter].
     *
     * Signed calendar days remaining are computed in [zoneId] (defaulting to `Europe/Madrid`):
     * - `> 60` days -> [FnmtRenewalWindowStatus.HEALTHY]
     * - `1..60` days -> [FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN]
     * - `<= 0` days -> [FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED]
     */
    fun evaluate(
        notAfter: Instant,
        now: Instant,
        zoneId: ZoneId = SPAIN_ZONE_ID,
    ): FnmtRenewalAssessment {
        val nowDate = now.localDateBounded(zoneId)
        val expiryDate = notAfter.localDateBounded(zoneId)
        val rawDaysRemaining = daysRemaining(notAfter = notAfter, now = now, zoneId = zoneId)

        val status = when {
            now.isAfter(notAfter) || rawDaysRemaining <= 0L ->
                FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED
            rawDaysRemaining <= ONLINE_RENEWAL_WINDOW_DAYS ->
                FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN
            else ->
                FnmtRenewalWindowStatus.HEALTHY
        }

        val effectiveDaysRemaining = if (now.isAfter(notAfter) && rawDaysRemaining > 0L) {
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

        return FnmtRenewalAssessment(
            status = status,
            daysRemaining = effectiveDaysRemaining,
            expiryDate = expiryDate,
            renewalOpensOn = renewalOpensOn,
            overlapsTaxWindow = overlappingTaxWindows.isNotEmpty(),
            overlappingTaxWindows = overlappingTaxWindows,
            renewalUrl = OFFICIAL_FNMT_RENEWAL_URL,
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
     * Returns the [SpanishTaxQuarterWindow] containing [date], or `null` if [date] falls outside
     * all four Spanish quarterly filing windows.
     */
    fun taxWindowForDate(date: LocalDate): SpanishTaxQuarterWindow? =
        SpanishTaxQuarterWindow.entries.firstOrNull { it.contains(date) }

    /**
     * Returns all distinct [SpanishTaxQuarterWindow]s that overlap the closed date range
     * `[startDate, endDate]`.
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
        FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED ->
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
