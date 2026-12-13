package dev.junta.firmamobile.puntosdgt

import java.time.LocalDate

/** Administrative dates are distinct: offence day for the cap, finality for the clean
 * period, and registration for the actual debit. Never backdate a later exception. */
internal class PointCalendar(private val start: LocalDate, private val through: LocalDate) {
    val days = sortedMapOf<LocalDate, PointDay>()
    val observations = mutableSetOf<Observation>()

    fun add(event: PointEvent) {
        when (event) {
            is PointPenalty -> schedule(event)
            is PartialCourse -> {
                require(event.startedOn >= start)
                day(event.completedOn)?.courses?.add(event)
            }
            is FinalLossNotice -> {
                require(event.decidedOn >= start)
                day(event.notifiedOn)?.notices?.add(event)
            }
            is LicenceReissued -> {
                require(event.coursePassedOn >= start)
                day(event.issuedOn)?.reissues?.add(event)
            }
        }
    }

    private fun day(on: LocalDate) = if (on <= through) days.getOrPut(on, ::PointDay) else null

    private fun schedule(penalty: PointPenalty) {
        require(penalty.offenceOn >= start)
        if (penalty.offenceOn > through) return
        val finalOn = penalty.finalOn
        if (finalOn == null || finalOn > through) {
            observations.add(Observation.NOT_FINAL)
            return
        }
        days.getOrPut(finalOn, ::PointDay).newFinalSanction = true
        val recorded = penalty.recordedOn
        // Art. 64.5: one calendar year to record a final sanction. No retroactive debit.
        val deadline = finalOn.plusYears(1)
        when {
            minOf(recorded ?: through, through) > deadline -> observations.add(Observation.RECORDING_EXPIRED)
            recorded == null || recorded > through -> observations.add(Observation.NOT_RECORDED)
            else -> days.getOrPut(recorded, ::PointDay).postings.add(penalty)
        }
    }
}

internal class PointDay {
    var newFinalSanction = false
    val postings = mutableListOf<PointPenalty>()
    val courses = mutableListOf<PartialCourse>()
    val notices = mutableListOf<FinalLossNotice>()
    val reissues = mutableListOf<LicenceReissued>()
}

internal class DayCaps {
    private class RunningTotal {
        var nominal = 0
        var unbounded = false
        val deductible get() = if (unbounded) nominal else minOf(nominal, DAY_LIMIT)
    }

    private val offences = mutableMapOf<LocalDate, RunningTotal>()

    /** Only the difference becomes due when another same-day offence reaches the registry. */
    fun additional(postings: List<PointPenalty>, notes: MutableSet<Observation>): Int =
        postings.groupBy { it.offenceOn }.entries.sumOf { (date, batch) ->
            val total = offences.getOrPut(date, ::RunningTotal)
            val previous = total.deductible
            total.nominal += batch.sumOf { it.points }
            total.unbounded = total.unbounded || batch.any { it.category.muyGraveUnbounded }
            if (total.nominal > total.deductible) notes.add(Observation.DAILY_CAP)
            total.deductible - previous
        }

    private companion object {
        const val DAY_LIMIT = 8
    }
}
