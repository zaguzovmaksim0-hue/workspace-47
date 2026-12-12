package dev.junta.firmamobile.apostilla

import java.time.LocalDate
import java.time.YearMonth
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentValidityTest {
    private val filing = LocalDate.of(2026, 2, 28)
    private val record = DocumentForSpain(
        country = "US",
        subject = Subject.NO_CRIMINAL_RECORD,
        form = DocumentForm.PUBLIC_ORIGINAL,
        procedure = Procedure.NATIONALITY_BY_RESIDENCE,
    )

    @Test
    fun aPrintedLimitTakesPriorityOverTheSixMonthDefaultAndIsNotADeadlineToFileAnAppeal() {
        val dates = DocumentDates.Printed(filing.minusMonths(1), filing.minusDays(1))
        val report = record.copy(dates = dates).validity()
        assertEquals(ValidityBasis.PRINTED, report.basis)
        assertEquals(filing.minusDays(1), report.limit)
        assertEquals(Timing.AFTER_LIMIT, report.timing)
        val ordinary = record.copy(procedure = Procedure.GENERAL, dates = dates)
        assertEquals(report, ordinary.validity())
        val longer = record.copy(dates = DocumentDates.Printed(filing.minusMonths(8), filing.plusWeeks(1)))
        assertEquals(Timing.BEFORE_LIMIT, longer.validity().timing)
    }

    @Test
    fun sixCalendarMonthsOnlyForNationalityCriminalCertificatesWithConfirmedAbsentExpiry() {
        val paper = record.copy(dates = DocumentDates.NoExpiry(LocalDate.of(2025, 8, 31)))
        assertEquals(ValidityBasis.NATIONALITY_RECORD, paper.validity().basis)
        assertEquals(filing, paper.validity().limit)
        assertEquals(Timing.AT_LIMIT, paper.validity().timing)
        assertEquals(Timing.BEFORE_LIMIT, paper.validity(filing.minusDays(1)).timing)
        assertEquals(Timing.AFTER_LIMIT, paper.validity(filing.plusDays(1)).timing)
        assertEquals(paper.validity(), paper.copy(subject = Subject.CRIMINAL_HISTORY).validity())
        listOf(
            record, paper.copy(subject = Subject.BIRTH), paper.copy(subject = Subject.ACADEMIC_CREDENTIAL),
            paper.copy(procedure = Procedure.GENERAL), paper.copy(procedure = Procedure.NON_UNIVERSITY_RECOGNITION),
            paper.copy(form = DocumentForm.PRIVATE), paper.copy(form = DocumentForm.OTHER_COPY),
        ).forEach { unknown ->
            assertEquals(ValidityBasis.UNKNOWN, unknown.validity().basis)
            assertEquals(Timing.UNKNOWN, unknown.validity().timing)
            assertNull(unknown.validity().limit)
        }
        assertEquals(ValidityBasis.UNKNOWN, paper.validity(filing.plusYears(1)).basis)
    }

    @Test
    fun inconsistentEvidenceCannotBePresentedAsUsableAndDoesNotChangeAuthentication() {
        listOf(
            DocumentDates.Printed(filing, filing.minusDays(1)), DocumentDates.NoExpiry(filing.plusDays(1)),
            DocumentDates.NoExpiry(LocalDate.MAX), DocumentDates.NoExpiry(LocalDate.MIN),
        ).forEach { dates ->
            val plan = prepareForSpain(record.copy(dates = dates), filing)
            assertEquals(ValidityBasis.INCONSISTENT, plan.validity.basis)
            assertNull(plan.validity.limit)
            assertEquals(Timing.UNKNOWN, plan.validity.timing)
            assertEquals(Basis.HAGUE, plan.authentication)
        }
    }

    @Test
    fun monthEndsUseTheOriginalIssueDateRegardlessOfTheAuthenticationRoute() {
        val random = Random(20160930)
        val issuers = listOf("CU", "RU", "FR", "DZ", "VN", "US")
        repeat(2048) {
            val applied = LocalDate.ofYearDay(2026, random.nextInt(365) + 1)
            val issued = applied.minusDays(random.nextInt(380).toLong())
            val month = YearMonth.from(issued).plusMonths(6)
            val expected = month.atDay(minOf(issued.dayOfMonth, month.lengthOfMonth()))
            val paper = record.copy(
                country = issuers[random.nextInt(issuers.size)],
                issuerIsNationality = true,
                dates = DocumentDates.NoExpiry(issued),
            )
            val result = paper.validity(applied)
            assertEquals(expected, result.limit)
            assertEquals(applied < expected, result.timing == Timing.BEFORE_LIMIT)
            assertEquals(applied == expected, result.timing == Timing.AT_LIMIT)
            assertEquals(applied > expected, result.timing == Timing.AFTER_LIMIT)
        }
    }

    private fun DocumentForSpain.validity(on: LocalDate = filing) = prepareForSpain(this, on).validity
}
