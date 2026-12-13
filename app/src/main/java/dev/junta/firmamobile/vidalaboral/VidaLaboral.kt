package dev.junta.firmamobile.vidalaboral

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.TreeMap

/** One row for each continuous period of alta. Do not include a seasonal contract's inactive gaps. */
enum class Schedule { FULL_TIME, PART_TIME, FIXED_DISCONTINUOUS }

/**
 * Verified contribution periods for the claim in question. Never infer these just from a C.T. code.
 * Split at changes of insurance or consumption of paro days. Retirement includes only combinable
 * periods for ONE pension. Supply no unverified credits, fictitious days or extra-pay equivalents.
 */
data class ContributionScope(
    val retirement: Boolean,
    val illness: Boolean,
    val birth: Boolean,
    val unusedParo: Boolean,
)

/**
 * [alta] and [baja] are effective first and last credited dates, BOTH inclusive; null end = still open.
 * Use the same local positive [employerKey] for the same employer, not names or tax IDs;
 * null denotes work on one's own account, never an unused employee unemployment contribution.
 */
data class WorkEntry(
    val alta: LocalDate,
    val baja: LocalDate?,
    val regime: Int,
    val employerKey: Int?,
    val schedule: Schedule,
    val credit: ContributionScope,
) {
    init {
        require(alta.year in SUPPORTED_YEARS)
        require(baja == null || (baja >= alta && baja.year in SUPPORTED_YEARS))
        require(regime > 0)
        require(employerKey == null || employerKey > 0)
        require(employerKey != null || (!credit.unusedParo && schedule == Schedule.FULL_TIME))
    }

    internal fun clipped(first: LocalDate, last: LocalDate): WorkSpan? {
        val start = maxOf(alta, first)
        val end = minOf(baja ?: last, last)
        return if (start <= end) WorkSpan(start, end) else null
    }
}

data class WorkSpan(val first: LocalDate, val last: LocalDate) {
    init {
        require(first <= last && first.year in SUPPORTED_YEARS && last.year in SUPPORTED_YEARS)
    }

    val days: Int get() = ChronoUnit.DAYS.between(first, last).toInt() + 1
}

/**
 * [registrationDays] includes every row. [netDays] never counts a date twice. The two overlap
 * categories can coincide (e.g. two jobs plus RETA), so do NOT subtract their sum from the gross.
 * RD 84/1996 art. 7.4: https://www.boe.es/buscar/act.php?id=BOE-A-1996-4447#a7
 */
@ConsistentCopyVisibility
data class WorkSummary internal constructor(
    val merged: List<WorkSpan>,
    val registrationDays: Int,
    val pluriempleoDays: Int,
    val pluriactividadDays: Int,
) {
    val netDays: Int get() = merged.sumOf { it.days }
    val extraRegistrationDays: Int get() = registrationDays - netDays
}

/** Offline analysis of normalized report entries, not an INSS eligibility decision. */
class VidaLaboral(entries: List<WorkEntry>) {
    internal val rows: List<WorkEntry>

    init {
        require(entries.size <= MAX_ENTRIES)
        rows = Collections.unmodifiableList(entries.toList())
    }

    /** Calendar days in alta through [referenceDate] inclusive, independent of CTP or benefit rules. */
    fun summary(referenceDate: LocalDate): WorkSummary {
        require(referenceDate.year in SUPPORTED_YEARS)
        fun List<WorkEntry>.spans() = mapNotNull { it.clipped(FIRST_DAY, referenceDate) }
        val spans = rows.spans()
        val byRegime = rows.groupBy { it.regime }.values
        val distinctRegimes = byRegime.flatMap { it.spans().union() }
        val multipleJobs = byRegime.flatMap { regime ->
            val byEmployer = regime.filter { it.employerKey != null }.groupBy { it.employerKey }
            byEmployer.values.flatMap { it.spans().union() }.union(MULTIPLE)
        }
        return WorkSummary(
            merged = Collections.unmodifiableList(spans.union()),
            registrationDays = spans.sumOf { it.days },
            pluriempleoDays = multipleJobs.union().sumOf { it.days },
            pluriactividadDays = distinctRegimes.union(MULTIPLE).sumOf { it.days },
        )
    }
}

/** Each span contributes +1 at its first day and -1 the day after its last. Group ties before counting. */
internal fun List<WorkSpan>.union(minActive: Int = 1): List<WorkSpan> {
    val changes = TreeMap<LocalDate, Int>()
    for (span in this) {
        changes[span.first] = changes.getOrDefault(span.first, 0) + 1
        val after = span.last.plusDays(1)
        changes[after] = changes.getOrDefault(after, 0) - 1
    }
    val merged = mutableListOf<WorkSpan>()
    var active = 0
    var start = FIRST_DAY
    for ((date, delta) in changes) {
        val wasCovered = active >= minActive
        active += delta
        if (!wasCovered && active >= minActive) start = date
        if (wasCovered && active < minActive) merged.add(WorkSpan(start, date.minusDays(1)))
    }
    return merged
}

internal val FIRST_DAY: LocalDate = LocalDate.parse("1900-01-01")
internal val LAST_DAY: LocalDate = LocalDate.parse("2200-12-31")
internal val SUPPORTED_YEARS = FIRST_DAY.year..LAST_DAY.year
private const val MULTIPLE = 2
// Bounds both memory and gross Int total: at most 10,000 × 301 × 366 days.
private const val MAX_ENTRIES = 10_000
