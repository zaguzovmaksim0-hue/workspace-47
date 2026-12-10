package dev.junta.firmamobile.browser.download

import kotlin.random.Random
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentDownloadFetchStatePropertyTest {
    @Test
    fun exhaustiveStateAndJobMatrixAcceptsOnlyActiveMatchingFetchingJob() {
        val activeCandidate = Job()
        val otherActive = Job()
        val completedCandidate = Job().apply { complete() }
        val cancelledCandidate = Job().apply { cancel() }
        try {
            val candidates = listOf(activeCandidate, completedCandidate, cancelledCandidate)
            for (state in DocumentDownloadState.entries) {
                for (candidate in candidates) {
                    val currents = listOf(null, candidate, otherActive)
                    for (current in currents) {
                        val expected = state == DocumentDownloadState.FETCHING &&
                            current === candidate &&
                            candidate.isActive
                        assertEquals(
                            "$state/${current === candidate}/${candidate.isActive}",
                            expected,
                            isCurrentFetch(state, current, candidate),
                        )
                    }
                }
            }
        } finally {
            activeCandidate.cancel()
            otherActive.cancel()
        }
    }

    @Test
    fun distinctActiveJobsNeverMatchEvenInFetchingState() {
        val first = Job()
        val second = Job()
        try {
            assertTrue(isCurrentFetch(DocumentDownloadState.FETCHING, first, first))
            assertFalse(isCurrentFetch(DocumentDownloadState.FETCHING, first, second))
            assertFalse(isCurrentFetch(DocumentDownloadState.FETCHING, second, first))
            assertFalse(isCurrentFetch(DocumentDownloadState.FETCHING, null, first))
        } finally {
            first.cancel()
            second.cancel()
        }
    }

    @Test
    fun seededLifecycleTransitionsImmediatelyInvalidateCurrentFetch() {
        val random = Random(13029)
        val states = DocumentDownloadState.entries
        repeat(200) {
            val job = Job()
            val other = Job()
            try {
                val state = states[random.nextInt(states.size)]
                val useSame = random.nextBoolean()
                val current = when {
                    random.nextInt(5) == 0 -> null
                    useSame -> job
                    else -> other
                }
                val expectedBefore = state == DocumentDownloadState.FETCHING && current === job
                assertEquals(expectedBefore, isCurrentFetch(state, current, job))
                if (random.nextBoolean()) {
                    job.complete()
                } else {
                    job.cancel()
                }
                assertFalse(isCurrentFetch(state, current, job))
                assertFalse(isCurrentFetch(DocumentDownloadState.FETCHING, job, job))
            } finally {
                job.cancel()
                other.cancel()
            }
        }
    }
}
