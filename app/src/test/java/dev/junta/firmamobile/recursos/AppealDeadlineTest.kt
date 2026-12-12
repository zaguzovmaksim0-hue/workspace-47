package dev.junta.firmamobile.recursos

import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppealDeadlineTest {
    private val coverage = LocalDate.of(2023, 1, 1)..LocalDate.of(2040, 12, 31)
    private val registry = FilingCalendar.registry(coverage, emptySet())
    private val court = FilingCalendar.court(coverage, setOf(day("2026-11-02")))
    private val alzada = Appeal(
        AppealRoute.ALZADA,
        ActStage.OPEN_ADMINISTRATIVE_ROUTE,
        AppealTrigger.EXPRESS_NOTICE,
        day("2026-01-31"),
        Procedure.STANDARD_CONFIRMED,
    )
    private val reposicion = alzada.copy(route = AppealRoute.REPOSICION, stage = ActStage.ENDS_ADMINISTRATIVE_ROUTE)
    private val judicial = reposicion.copy(route = AppealRoute.CONTENCIOSO)
    private val review = alzada.copy(route = AppealRoute.EXTRAORDINARY_REVIEW, stage = ActStage.FIRM_ACT)

    @Test
    fun monthEndAndResidenceAndAuthorityClosuresAreNotRegistryClosures() {
        val residence = mutableSetOf(day("2026-03-02"))
        val combined = FilingCalendar.administrative(coverage, residence, setOf(day("2026-03-03")))
        residence.clear()
        for (appeal in listOf(alzada, reposicion)) {
            val estimate = estimate(appeal, combined)
            assertEquals(day("2026-02-28"), estimate.nominal)
            assertEquals(day("2026-03-04"), estimate.due)
            assertEquals(CalendarScope.RESIDENCE_AND_AUTHORITY, estimate.scope)
            assertEquals(day("2026-03-02"), estimate(appeal, registry).due)
            assertEquals(day("2026-08-10"), estimate(appeal.copy(date = day("2026-07-10")), registry).due)
        }
    }

    @Test
    fun silenceHasAnOpeningNotAFictitiousExpiryAndJudicialSilenceNeedsReview() {
        for (trigger in listOf(AppealTrigger.NEGATIVE_SILENCE, AppealTrigger.POSITIVE_SILENCE)) {
            for (appeal in listOf(alzada, reposicion)) {
                assertEquals(
                    AppealResult.OpenFrom(day("2026-02-01")),
                    AppealDeadlines.calculate(appeal.copy(trigger = trigger), null),
                )
            }
            assertEquals(
                AppealResult.Review(ReviewReason.JUDICIAL_SILENCE),
                AppealDeadlines.calculate(judicial.copy(trigger = trigger), court),
            )
        }
    }

    @Test
    fun extraordinaryReviewDependsOnTheGroundAndItsOwnTrigger() {
        val factual = review.copy(trigger = AppealTrigger.FACT_ERROR_NOTICE, date = day("2024-02-29"))
        assertEquals(day("2028-02-29"), estimate(factual, registry).due)
        for (trigger in listOf(
            AppealTrigger.ESSENTIAL_DOCUMENT_KNOWN,
            AppealTrigger.FALSE_EVIDENCE_JUDGMENT_FINAL,
            AppealTrigger.OFFENCE_JUDGMENT_FINAL,
        )) {
            assertEquals(day("2026-04-30"), estimate(review.copy(trigger = trigger), registry).due)
        }
        needsReview(review, registry)
        needsReview(factual.copy(stage = alzada.stage), registry)
        needsReview(reposicion.copy(trigger = factual.trigger), registry)
    }

    @Test
    fun factualReviewCanStillExpireIn2026ForANoticeFromBeforeTheWinterCourtReform() {
        val event = day("2022-12-21")
        val factual = review.copy(trigger = AppealTrigger.FACT_ERROR_NOTICE, date = event)
        assertEquals(day("2026-12-21"), estimate(factual, registry).due)
        needsReview(judicial.copy(date = event), court)
    }

    @Test
    fun augustSuspendsOnlyOrdinaryJudicialProceedingsAndChristmasOnlyRollsTheLastDay() {
        listOf(
            Triple("2026-06-10", "2026-09-10", "2026-09-10"),
            Triple("2026-07-15", "2026-10-15", "2026-10-15"),
            Triple("2026-07-31", "2026-10-31", "2026-11-03"),
            Triple("2026-08-01", "2026-11-01", "2026-11-03"),
            Triple("2026-08-31", "2026-11-01", "2026-11-03"),
            Triple("2025-05-31", "2025-07-31", "2025-07-31"),
            Triple("2026-10-24", "2026-12-24", "2027-01-07"),
            Triple("2026-11-06", "2027-01-06", "2027-01-07"),
            Triple("2026-12-15", "2027-02-15", "2027-02-15"),
        ).forEach { (start, nominal, due) ->
            val estimate = estimate(judicial.copy(date = day(start)), court)
            assertEquals(start, day(nominal), estimate.nominal)
            assertEquals(start, day(due), estimate.due)
        }
        val closedJuly = FilingCalendar.court(coverage, setOf(day("2026-07-31")))
        assertEquals(day("2026-09-01"), estimate(judicial.copy(date = day("2026-05-31")), closedJuly).due)
    }

    @Test
    fun noDateForAnUnavailableRouteSpecialProcedureOrUnconfirmedTrigger() {
        for (stage in listOf(ActStage.ALZADA_DECIDED, ActStage.REPOSICION_DECIDED)) {
            needsReview(alzada.copy(stage = stage), registry)
            needsReview(reposicion.copy(stage = stage), registry)
            assertEquals(day("2026-03-31"), estimate(judicial.copy(stage = stage), court).due)
        }
        needsReview(judicial.copy(stage = ActStage.REPOSICION_PENDING), court)
        needsReview(judicial.copy(stage = alzada.stage), court)
        needsReview(reposicion.copy(stage = alzada.stage), registry)
        needsReview(alzada.copy(stage = reposicion.stage), registry)
        needsReview(judicial.copy(trigger = AppealTrigger.UNKNOWN), court)
        for (procedure in Procedure.entries - Procedure.STANDARD_CONFIRMED) {
            needsReview(judicial.copy(procedure = procedure, date = day("2026-08-15")), court)
        }
        for (date in listOf(null, LocalDate.MIN, LocalDate.MAX)) needsReview(alzada.copy(date = date), registry)
    }

    @Test
    fun unavailableCalendarOrAnUnverifiedDayDuringRollForwardCannotYieldAnEstimate() {
        needsReview(alzada, court)
        needsReview(judicial, registry)
        needsReview(alzada, null)
        needsReview(alzada, FilingCalendar.registry(day("2026-03-01")..coverage.endInclusive, emptySet()))
        needsReview(alzada, FilingCalendar.registry(coverage.start..day("2026-03-01"), emptySet()))
    }

    @Test
    fun seededMonthArithmeticSkipsAugustWithoutLosingMonthEndsOrCrossingAnUncoveredDay() {
        val random = Random(0x3434)
        repeat(1_500) {
            val start = coverage.start.plusDays(random.nextLong(5_000))
            val route = listOf(alzada, reposicion, judicial).random(random)
            val inCourt = route == judicial
            val augustNotice = inCourt && start.month == Month.AUGUST
            var target = YearMonth.from(start)
            repeat(if (inCourt) 2 else 1) {
                target = target.plusMonths(1)
                if (inCourt && target.month == Month.AUGUST) target = target.plusMonths(1)
            }
            val nominal = if (augustNotice) start.withMonth(11).withDayOfMonth(1)
            else target.atDay(start.dayOfMonth.coerceAtMost(target.lengthOfMonth()))
            val daysOff = (0L..random.nextLong(6)).map(nominal::plusDays).toSet()
            val calendar = if (inCourt) FilingCalendar.court(coverage, daysOff)
            else FilingCalendar.registry(coverage, daysOff)
            val estimate = estimate(route.copy(date = start), calendar)
            val expected = generateSequence(nominal) { it.plusDays(1) }.first {
                val closed = it.monthValue == 8 || it.monthValue == 12 && it.dayOfMonth >= 24 ||
                    it.monthValue == 1 && it.dayOfMonth <= 6
                it.dayOfWeek.value <= 5 && it !in daysOff && !(inCourt && closed)
            }
            assertEquals(start.toString(), nominal, estimate.nominal)
            assertEquals(start.toString(), expected, estimate.due)
        }
    }

    private fun day(value: String) = LocalDate.parse(value)

    private fun needsReview(appeal: Appeal, calendar: FilingCalendar?) {
        assertTrue(appeal.toString(), AppealDeadlines.calculate(appeal, calendar) is AppealResult.Review)
    }

    private fun estimate(appeal: Appeal, calendar: FilingCalendar) =
        AppealDeadlines.calculate(appeal, calendar) as AppealResult.Estimate
}
