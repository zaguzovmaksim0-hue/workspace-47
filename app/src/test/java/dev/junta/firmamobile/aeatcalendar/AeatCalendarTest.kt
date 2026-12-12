package dev.junta.firmamobile.aeatcalendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AeatCalendarTest {
    private val start = LocalDate.of(2026, 1, 1)
    private val end = LocalDate.of(2026, 12, 31)

    private fun calendar(
        schedule: AeatSchedule,
        debit: AeatDebit = AeatDebit.NONE,
        from: LocalDate = start,
        through: LocalDate = end,
    ) = AeatCalendar(AeatScope.AEAT_GENERAL, setOf(AeatSelection(schedule, debit)), from, through)

    // Independent fixtures in tax-period order: Dec 2025 to Nov 2026, or Q4 2025 to Q3 2026.
    // MMDD pairs read from AEAT's Calendario anual and Plazos de domiciliación, not date arithmetic.
    @Test
    fun monthlyDatesMatchTheTwoAeatColumnsIncludingTheShortFebruaryAndDecemberHoliday() {
        checkSeries(
            AeatSchedule.M303_MONTHLY,
            "0130 0302 0330 0430 0601 0630 0730 0831 0930 1030 1130 1230",
            "0127 0225 0325 0427 0527 0625 0727 0826 0925 1027 1125 1224",
        )
        for (schedule in listOf(AeatSchedule.M111_MONTHLY, AeatSchedule.M115_MONTHLY)) {
            checkSeries(
                schedule,
                "0120 0220 0320 0420 0520 0622 0720 0820 0921 1020 1120 1221",
                "0115 0217 0316 0415 0515 0617 0715 0817 0916 1015 1117 1216",
            )
        }
        checkSeries(AeatSchedule.M349_MONTHLY, "0130 0220 0320 0420 0520 0622 0720 0921 0921 1020 1120 1221")
    }

    @Test
    fun fourthQuarterIsNotInterchangeableWithAnOrdinaryQuarterOrAnnualSummary() {
        for (schedule in listOf(AeatSchedule.M303_QUARTERLY, AeatSchedule.M130_QUARTERLY)) {
            checkSeries(schedule, "0130 0420 0720 1020", "0127 0415 0715 1015")
        }
        for (schedule in listOf(AeatSchedule.M111_QUARTERLY, AeatSchedule.M115_QUARTERLY)) {
            checkSeries(schedule, "0120 0420 0720 1020", "0115 0415 0715 1015")
        }
        checkSeries(AeatSchedule.M349_QUARTERLY, "0130 0420 0720 1020")
        checkSeries(AeatSchedule.M390, "0130")
        checkSeries(AeatSchedule.M190, "0202")
        checkSeries(AeatSchedule.M180, "0202")
        checkSeries(AeatSchedule.RENTA_100, "0630", "0625")
    }

    @Test
    fun holidayAndWeekendAdjustmentsAreThePublishedDatesNotFlatOffsets() {
        assertEquals(DayOfWeek.SATURDAY, LocalDate.of(2026, 1, 31).dayOfWeek)
        assertEquals(LocalDate.of(2026, 2, 2), calendar(AeatSchedule.M190).deadlines.single().date)
        val june = LocalDate.of(2026, 6, 20)
        assertEquals(DayOfWeek.SATURDAY, june.dayOfWeek)
        val adjusted = calendar(AeatSchedule.M111_MONTHLY, from = june, through = june.plusDays(2))
        assertEquals(june.plusDays(2), adjusted.deadlines.single().date)
        val dec = calendar(AeatSchedule.M303_MONTHLY, AeatDebit.STANDARD, LocalDate.of(2026, 12, 1))
        assertEquals(listOf(24, 30), dec.deadlines.map { it.date.dayOfMonth })
        assertEquals(listOf(AeatClosing.DIRECT_DEBIT, AeatClosing.FILING), dec.deadlines.map { it.closing })
        // The debit close for the Jan VAT period falls in February; the filing closes in March.
        val feb = calendar(AeatSchedule.M303_MONTHLY, AeatDebit.STANDARD, start.plusMonths(1), start.plusMonths(2))
        assertEquals(AeatClosing.DIRECT_DEBIT, feb.deadlines.single().closing)
        assertEquals(YearMonth.of(2026, 1), feb.deadlines.single().periodEnd)
    }

    @Test
    fun secondInstalmentOnlyIsAnExplicitRentaExceptionNotANovemberChargeReminder() {
        val renta = AeatSchedule.RENTA_100
        val deadline = LocalDate.of(2026, 6, 30)
        assertEquals(AeatClosing.FILING, calendar(renta).deadlines.single().closing)
        val second = calendar(renta, AeatDebit.RENTA_SECOND_ONLY).deadlines
        assertEquals(listOf(deadline, deadline), second.map { it.date })
        assertEquals(setOf(AeatClosing.RENTA_SECOND_ONLY, AeatClosing.FILING), second.map { it.closing }.toSet())
        assertEquals(listOf("2025", "2025"), second.map { it.periodLabel })
        assertEquals("4T 2025", calendar(AeatSchedule.M130_QUARTERLY).deadlines.first().periodLabel)
        assertEquals("2025-12", calendar(AeatSchedule.M303_MONTHLY).deadlines.first().periodLabel)
    }

    @Test
    fun noUnsupportedScopeDateOrAmbiguousModelFrequencyIsSilentlyAccepted() {
        val monthly = AeatSelection(AeatSchedule.M303_MONTHLY)
        val quarterly = AeatSelection(AeatSchedule.M303_QUARTERLY)
        val scope = AeatScope.AEAT_GENERAL
        invalid { AeatCalendar(scope, emptySet(), start, end) }
        invalid { AeatCalendar(scope, setOf(monthly, quarterly), start, end) }
        for (other in AeatScope.entries - scope) {
            invalid { AeatCalendar(other, setOf(monthly), start, end) }
        }
        for ((first, last) in listOf(start.minusDays(1) to end, start to end.plusDays(1), end to start)) {
            invalid { AeatCalendar(scope, setOf(monthly), first, last) }
        }
        for (schedule in AeatSchedule.entries - AeatSchedule.RENTA_100) {
            invalid { calendar(schedule, AeatDebit.RENTA_SECOND_ONLY) }
        }
        for (info in listOf(AeatSchedule.M349_MONTHLY, AeatSchedule.M349_QUARTERLY,
            AeatSchedule.M390, AeatSchedule.M190, AeatSchedule.M180)) {
            invalid { calendar(info, AeatDebit.STANDARD) }
        }
    }

    @Test
    fun fixedSeedClosedIntervalsMatchFilteringTheCompleteYearWithoutLosingCoincidences() {
        val random = Random(20261212)
        val scope = AeatScope.AEAT_GENERAL
        val plans = AeatSchedule.entries.groupBy { it.form }
        val all = AeatSchedule.entries.associateWith { schedule ->
            val option = if (schedule.acceptsDebit) AeatDebit.STANDARD else AeatDebit.NONE
            calendar(schedule, option).deadlines
        }
        assertEquals(72, all.values.flatten().count { it.closing == AeatClosing.FILING })
        assertEquals(53, all.values.flatten().count { it.closing == AeatClosing.DIRECT_DEBIT })
        repeat(1024) {
            val choices = plans.values.map { choices ->
                val schedule = choices.random(random)
                AeatSelection(schedule, if (schedule.acceptsDebit) AeatDebit.STANDARD else AeatDebit.NONE)
            }.toSet()
            val a = start.plusDays(random.nextLong(365))
            val b = start.plusDays(random.nextLong(365))
            val range = minOf(a, b)..maxOf(a, b)
            val expected = choices.flatMap { all.getValue(it.schedule) }.filter { it.date in range }
            val actual = AeatCalendar(scope, choices, range.start, range.endInclusive).deadlines
            assertEquals(expected.toSet(), actual.toSet())
            assertEquals(expected.size, actual.size)
            assertTrue(actual.zipWithNext().all { (first, next) -> first.date <= next.date })
        }
    }

    private fun checkSeries(schedule: AeatSchedule, filing: String, debit: String? = null) {
        val step = when (schedule.frequency) {
            AeatFrequency.MONTHLY -> 1L
            AeatFrequency.QUARTERLY -> 3L
            AeatFrequency.ANNUAL -> 12L
        }
        val periods = List((12 / step).toInt()) { YearMonth.of(2025, 12).plusMonths(it * step) }
        val events = calendar(schedule, if (debit == null) AeatDebit.NONE else AeatDebit.STANDARD).deadlines
        val filings = events.filter { it.closing == AeatClosing.FILING }
        assertEquals(periods, filings.map { it.periodEnd })
        assertEquals(dates(filing), filings.map { it.date })
        assertEquals(filings, calendar(schedule).deadlines)
        val debits = events.filter { it.closing == AeatClosing.DIRECT_DEBIT }
        assertEquals(debit?.let { periods }.orEmpty(), debits.map { it.periodEnd })
        assertEquals(debit?.let(::dates).orEmpty(), debits.map { it.date })
        assertTrue(events.all { it.schedule == schedule && it.date.dayOfWeek.value <= 5 })
        assertTrue(debits.zip(filings).all { (close, file) -> close.date < file.date })
    }

    private fun dates(pairs: String) = pairs.split(' ').map {
        LocalDate.of(2026, it.take(2).toInt(), it.takeLast(2).toInt())
    }

    private fun invalid(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }
}
