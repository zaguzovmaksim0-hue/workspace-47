package dev.junta.firmamobile.docintel

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdministrativeDeadlinesTest {
    private val registry = JuntaCalendar.SingleElectronicRegistry
    private val jerez = AndalusianCity.JEREZ_DE_LA_FRONTERA
    private val cadiz = AndalusianCity.CADIZ
    private val counter = JuntaCalendar.Counter(jerez, cadiz)

    @Test fun calendarDaysAndWorkingDaysDoNotShareTheSameCountingRule() {
        checkDate("2026-04-10", "3 días naturales", "2026-04-13")
        checkDate("2026-04-10", "3 días hábiles", "2026-04-15")
        checkDate("2026-04-01", "1 día hábil", "2026-04-06")
        checkDate("2026-04-01", "1 día natural", "2026-04-06")
        checkDate("2026-12-31", "1 día natural", "2027-01-04")
        checkDate("2027-03-24", "1 día hábil", "2027-03-29")
    }

    @Test fun correspondingDateBeforeHolidayAdjustmentEvenAtMonthEnd() {
        checkDate("2026-01-31", "un mes", "2026-03-02")
        checkDate("2027-01-31", "un mes", "2027-03-02")
        checkDate("2026-03-31", "un mes", "2026-04-30")
        checkDate("2026-08-31", "dos meses", "2026-11-03")
        checkDate("2026-11-30", "un mes", "2026-12-30")
    }

    @Test fun localHolidaysApplyAtEitherCounterEndButNotToTheJuntaSingleElectronicRegistry() {
        checkDate("2026-05-08", "1 día hábil", "2026-05-11")
        checkDate("2026-05-08", "1 día hábil", "2026-05-12", counter)
        checkDate("2026-10-06", "1 día natural", "2026-10-08", counter)
        checkDate("2027-04-23", "1 día hábil", "2027-04-27", JuntaCalendar.Counter(cadiz, jerez))
        checkDate("2027-02-05", "1 día hábil", "2027-02-09", counter)
        val others = JuntaCalendar.Counter(AndalusianCity.MALAGA, AndalusianCity.SEVILLA)
        checkDate("2026-08-18", "1 día hábil", "2026-08-20", others)
        checkDate("2027-05-26", "1 día hábil", "2027-05-28", others)
    }

    @Test fun unknownCalendarsOrYearsNeverFallBackToWeekdays() {
        for (date in listOf("2025-12-31", "2027-12-31", "2028-01-01")) {
            assertEquals(DeadlineResult.Unavailable.UNKNOWN_CALENDAR, estimate(document(), inputs(date)))
        }
        assertEquals(DeadlineResult.Unavailable.UNKNOWN_CALENDAR, estimate(document(), inputs(calendar = null)))
        assertEquals(DeadlineResult.Unavailable.UNCONFIRMED_RULE,
            estimate(document(), DeadlineInputs(ProcedureRule.SPECIAL_OR_UNKNOWN, registry, inputs().confirmed)))
    }

    @Test fun neverUsesTheLetterDateAndWillNotGuessAmidMultipleTermsOrMissingText() {
        val missing = DeadlineInputs(ProcedureRule.CONFIRMED_COMMON_ARTICLE_30, registry, null)
        assertEquals(DeadlineResult.Unavailable.UNKNOWN_TRIGGER, estimate(document(), missing))
        val other = DeadlineInputs(ProcedureRule.CONFIRMED_COMMON_ARTICLE_30, registry,
            ConfirmedTrigger(TermAnchor.PUBLICATION, LocalDate.of(2026, 9, 22)))
        assertEquals(DeadlineResult.Unavailable.UNKNOWN_TRIGGER, estimate(document(), other))
        val noAnchor = parse("Fecha del documento: 01/01/2026\nPlazo: 10 días hábiles")
        assertEquals(DeadlineResult.Unavailable.UNKNOWN_TRIGGER, estimate(noAnchor, inputs()))
        assertEquals(DeadlineResult.Unavailable.UNKNOWN_UNIT, estimate(document("10 días"), inputs()))
        assertEquals(DeadlineResult.Unavailable.AMBIGUOUS_TEXT, estimate(parse("Plazo: 10 días\nPlazo: 3 días"), inputs()))
        assertEquals(DeadlineResult.Unavailable.AMBIGUOUS_TEXT, estimate(parse("Plazo: 3 días", 2), inputs()))
        val published = parse("Plazo de 1 día natural desde el día siguiente al de la publicación.")
        val result = estimate(published, other) as DeadlineResult.Estimate
        assertEquals(LocalDate.of(2026, 9, 23), result.date)
    }

    @Test fun specialRegimeOrAlteredProcedureWarningsOverrideEvenAnExplicitOrdinaryChoice() {
        val period = "Plazo de 10 días hábiles desde el día siguiente al de la notificación."
        for (heading in listOf(
            "Agencia Tributaria", "Tributos y aduanas", "Seguridad Social", "Prestación por desempleo",
            "Sanción de tráfico", "Oficina de Extranjería", "Protección internacional y asilo",
            "Procedimiento de urgencia", "Acuerdo de ampliación de plazos", "Suspensión del plazo",
            "Notificación en comparecencia electrónica", "Silencio administrativo", "Procedimiento judicial",
            "Recurso contencioso-administrativo", "Legislación especial", "Plazo distinto por normativa específica",
        )) {
            val result = parse("$heading\n$period")
            assertEquals(1, result.terms.size)
            assertEquals(heading, DeadlineResult.Unavailable.UNCONFIRMED_RULE, estimate(result, inputs()))
        }
        val held = OfficialPageCollector().apply {
            accept(1, period)
            accept(2, "Ampliación del plazo")
        }.finish(PdfRead.Complete(2, 2))
        assertEquals(DeadlineResult.Unavailable.UNCONFIRMED_RULE, estimate(held, inputs()))
    }

    @Test fun unrecognizedAdditionalPeriodNeverChoosesFirstTermByDefault() {
        val text = "Plazo de diez días hábiles desde el día siguiente al de la notificación."
        val other = "Plazo de interposición de recurso: 1 mes"
        assertEquals(DeadlineResult.Unavailable.AMBIGUOUS_TEXT, estimate(parse("$text\n$other"), inputs()))
    }

    @Test fun anySecondWrittenOrSplitPeriodBlocksAComputedDateEvenWithOnlyOneRecognizedTerm() {
        val period = "Dispone de diez días hábiles desde el día siguiente al de la notificación."
        for (other in listOf(
            "Recurso de reposición: un mes.",
            "Audiencia en cinco días naturales.",
            "Para alegaciones: cinco\ndías.",
            "Resolución en tres semanas.",
            "Revisión en un año.",
            "Recurso: veinticuatro horas.",
            "Revisión: DOS (2) MESES.",
        )) {
            for (line in listOf("$other $period", "$period\n$other")) {
                val summary = parse(line)
                assertEquals(line, 1, summary.terms.size)
                assertEquals(line, DeadlineResult.Unavailable.AMBIGUOUS_TEXT, estimate(summary, inputs()))
            }
        }
        assertTrue(estimate(parse("Referencia interna: 2026\n$period"), inputs()) is DeadlineResult.Estimate)
    }

    @Test fun fixedSeedCrossChecksTheEntirePublishedRangeWithIndependentCalendarLists() {
        val official = listOf(
            "01-01 01-06 02-28 04-02 04-03 05-01 08-15 10-12 11-02 12-07 12-08 12-25",
            "01-01 01-06 03-01 03-25 03-26 05-01 08-16 10-12 11-01 12-06 12-08 12-25",
        ).flatMapIndexed { i, line -> line.split(" ").map { LocalDate.parse("${2026 + i}-$it") } }.toSet()
        fun open(day: LocalDate): Boolean =
            day.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) && day !in official
        val random = Random(39_2015)
        val start = LocalDate.of(2026, 1, 1)
        repeat(360) {
            val trigger = start.plusDays(random.nextLong(0L, 690L))
            val n = random.nextInt(2, 21)
            val expected = generateSequence(trigger.plusDays(1)) { it.plusDays(1) }.filter(::open).take(n).last()
            val result = estimate(document("$n días hábiles"), inputs(trigger.toString()))
            assertTrue(result is DeadlineResult.Estimate)
            assertEquals(expected, (result as DeadlineResult.Estimate).date)
            assertEquals(trigger, result.basis.effectiveDate)
        }
    }

    private fun inputs(date: String = "2026-05-08", calendar: JuntaCalendar? = registry) = DeadlineInputs(
        ProcedureRule.CONFIRMED_COMMON_ARTICLE_30, calendar,
        ConfirmedTrigger(TermAnchor.NOTIFICATION, LocalDate.parse(date)),
    )

    private fun document(term: String = "1 día hábil") =
        parse("Plazo de $term desde el día siguiente al de la notificación.")

    private fun parse(line: String, pages: Int = 1) = OfficialPageCollector().apply {
        accept(1, line)
    }.finish(PdfRead.Complete(pages, 1))

    private fun estimate(summary: DocumentReading.Summary, inputs: DeadlineInputs) =
        AdministrativeDeadlines.estimate(summary, inputs)

    private fun checkDate(trigger: String, term: String, expected: String, calendar: JuntaCalendar = registry) {
        val result = estimate(document(term), inputs(trigger, calendar)) as DeadlineResult.Estimate
        assertEquals("$trigger $term", LocalDate.parse(expected), result.date)
    }
}
