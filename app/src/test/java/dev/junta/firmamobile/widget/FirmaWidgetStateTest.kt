package dev.junta.firmamobile.widget

import dev.junta.firmamobile.certificate.CertificateSummary
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmaWidgetStateTest {
    private val now = Instant.parse("2028-03-25T13:00:00Z")
    private val sentinel = "PRIVATE-OWNER-OR-ISSUER"

    private fun sample(until: Instant, start: Instant = now.minusSeconds(1)) =
        CertificateSummary(sentinel, sentinel, start, until)

    @Test
    fun dateProjectionDisclosesNoIdentityAndExpiryIsStrict() {
        val random = Random(157)
        repeat(400) {
            val remaining = random.nextLong(-90, 366)
            val summary = sample(now.plus(remaining, ChronoUnit.DAYS), now.minus(400, ChronoUnit.DAYS))
            val state = FirmaWidgetState.fromSummary(summary, now)
            assertFalse(state.toString().contains(sentinel))
            assertEquals(remaining < 0, state.status == WidgetCertStatus.EXPIRED)
            assertEquals(remaining in 0..60, state.status == WidgetCertStatus.RENEWAL_WINDOW)
        }
    }

    @Test
    fun noPrematureExpiryOrMisleadingRenewalOfAnUnusableCertificate() {
        assertEquals(WidgetCertStatus.RENEWAL_WINDOW, FirmaWidgetState.fromSummary(sample(now), now).status)
        assertEquals(WidgetCertStatus.EXPIRED, FirmaWidgetState.fromSummary(sample(now.minusNanos(1)), now).status)
        val future = sample(now.plusSeconds(60), now.plusNanos(1))
        assertEquals(WidgetCertStatus.NOT_YET_VALID, FirmaWidgetState.fromSummary(future, now).status)
        assertNull(FirmaWidgetState.fromSummary(null, now).daysRemaining)
    }

    @Test
    fun onlyOwnedIdsAreUpdatedAndUnexpectedRepeatsAreDropped() {
        val ids = FirmaStatusWidgetProvider.filterOwnedWidgetIds(intArrayOf(1, 2, 3, 2), intArrayOf(2, 4))
        assertEquals(listOf(2), ids.toList())
    }

    @Test
    fun refreshDoesNotDropALateSelectionOrExposeAnEarlierOwnersState() = runBlocking {
        with(FirmaStatusWidgetProvider) {
            assertTrue(enqueueRefresh(intArrayOf(7)))
            assertEquals(listOf(7), drainOrFinishRefresh(true).toList())
            assertFalse(enqueueRefresh(intArrayOf(7, 8)))
            assertTrue(finishRefreshPreservingOverflow())
            assertTrue(enqueueRefresh(intArrayOf(8)))
            assertEquals(listOf(7, 8), drainOrFinishRefresh(true).toList())
            assertTrue(drainOrFinishRefresh(true).isEmpty())
            assertEquals(SAFE_FALLBACK_STATE, runSafeWidgetLoad { error(sentinel) })
            assertEquals(SAFE_FALLBACK_STATE, runSafeWidgetLoad(1) { delay(30); error(sentinel) })
            assertTrue(runCatching { runSafeWidgetLoad { throw CancellationException() } }
                .exceptionOrNull() is CancellationException)
        }
    }
}
