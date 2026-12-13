package dev.junta.firmamobile.vidalaboral

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

internal val employeeCredit = ContributionScope(retirement = true, illness = true, birth = true, unusedParo = true)

internal fun row(
    start: String,
    end: String? = null,
    employer: Int? = 1,
    regime: Int = 111,
    schedule: Schedule = Schedule.FULL_TIME,
    credit: ContributionScope = employeeCredit,
) = WorkEntry(LocalDate.parse(start), end?.let { LocalDate.parse(it) }, regime, employer, schedule, credit)

class VidaLaboralTest {
    private val cutoff = LocalDate.parse("2024-03-01")

    @Test
    fun inclusiveLeapDayAndDoubleOverlapCountOnlyOnce() {
        val one = row("2024-02-27", "2024-02-29")
        val two = row("2024-02-29", "2024-03-03", employer = 2)
        val own = row("2024-02-29", null, null, 521, Schedule.FULL_TIME, employeeCredit.copy(unusedParo = false))
        val summary = VidaLaboral(listOf(own, two, one)).summary(cutoff)
        assertEquals(7, summary.registrationDays)
        assertEquals(4, summary.netDays)
        assertEquals(3, summary.extraRegistrationDays)
        assertEquals(1, summary.pluriempleoDays)
        assertEquals(2, summary.pluriactividadDays)
        assertEquals(listOf(WorkSpan(one.alta, cutoff)), summary.merged)
    }

    @Test
    fun duplicateEmployerAndAdjacentRowsDoNotCreateAnExtraJob() {
        val one = row("2024-02-27", "2024-02-28")
        val adjacent = row("2024-02-29", "2024-02-29")
        val later = row("2024-03-02")
        val input = mutableListOf(one, one, adjacent, later)
        val history = VidaLaboral(input)
        input.clear()
        val summary = history.summary(cutoff)
        assertEquals(5, summary.registrationDays)
        assertEquals(3, summary.netDays)
        assertEquals(0, summary.pluriempleoDays)
        assertEquals(0, summary.pluriactividadDays)
        assertEquals(1, summary.merged.size)
        assertEquals(2, history.summary(later.alta).merged.size)
        assertEquals(0, history.summary(one.alta.minusDays(1)).netDays)
    }

    @Test
    fun seededIntervalSweepAgreesWithDayByDayOracle() {
        val random = Random(24302L)
        val floor = cutoff.minusDays(40)
        repeat(300) {
            val rows = List(random.nextInt(30)) {
                val start = floor.plusDays(random.nextInt(50).toLong())
                val end = if (random.nextInt(5) == 0) null else start.plusDays(random.nextInt(16).toLong())
                WorkEntry(start, end, 1 + random.nextInt(3), 1 + random.nextInt(4), Schedule.PART_TIME, employeeCredit)
            }
            val daily = (0..40L).map { offset ->
                val date = floor.plusDays(offset)
                rows.filter { it.alta <= date && (it.baja == null || date <= it.baja) }
            }
            val result = VidaLaboral(rows).summary(cutoff)
            val sameRegime = daily.count { day ->
                day.groupBy { it.regime }.values.any { group -> group.distinctBy { it.employerKey }.size > 1 }
            }
            val different = daily.count { day -> day.distinctBy { it.regime }.size > 1 }
            assertEquals(daily.sumOf { it.size }, result.registrationDays)
            assertEquals(daily.count { it.isNotEmpty() }, result.netDays)
            assertEquals(sameRegime, result.pluriempleoDays)
            assertEquals(different, result.pluriactividadDays)
            assertEquals(result, VidaLaboral(rows.reversed()).summary(cutoff))
        }
    }

    @Test
    fun rejectsInvertedAndUnboundedRecordsBeforeArithmetic() {
        assertThrows(IllegalArgumentException::class.java) { row("2024-02-29", "2024-02-28") }
        assertThrows(IllegalArgumentException::class.java) { row("2020-01-01", employer = null) }
        assertThrows(IllegalArgumentException::class.java) { row("2020-01-01", regime = 0) }
        assertThrows(IllegalArgumentException::class.java) { row("2020-01-01", employer = -1) }
        assertThrows(IllegalArgumentException::class.java) { VidaLaboral(emptyList()).summary(LocalDate.MAX) }
        val item = row("2020-01-01")
        assertThrows(IllegalArgumentException::class.java) { VidaLaboral(List(10_001) { item }) }
    }
}
