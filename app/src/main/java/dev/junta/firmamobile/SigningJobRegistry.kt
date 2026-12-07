package dev.junta.firmamobile

import java.util.UUID
import kotlinx.coroutines.Job

/** Registration, not Job.isActive, owns the slot from LAZY creation through final cleanup. */
internal class SigningJobRegistry {
    private class Entry(val requestId: UUID, val job: Job, var cancellationClaimed: Boolean = false)
    private var active: Entry? = null

    @Synchronized
    fun register(requestId: UUID, job: Job): Boolean {
        if (active != null || job.isCompleted || job.isCancelled) return false
        val entry = Entry(requestId, job)
        active = entry
        job.invokeOnCompletion { clear(entry) }
        return true
    }

    @Synchronized
    fun jobFor(requestId: UUID): Job? = active?.takeIf { it.requestId == requestId }?.job

    @Synchronized
    fun takeForCancellation(requestId: UUID?, coordinatorAccepted: Boolean): Job? {
        val entry = active?.takeUnless { it.cancellationClaimed } ?: return null
        val matches = requestId == null || (coordinatorAccepted && entry.requestId == requestId)
        return if (matches) {
            entry.cancellationClaimed = true
            entry.job
        } else null
    }

    @Synchronized
    private fun clear(entry: Entry) {
        if (active === entry) active = null
    }
}
