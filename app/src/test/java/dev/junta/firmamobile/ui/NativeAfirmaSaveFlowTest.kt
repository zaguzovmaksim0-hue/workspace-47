package dev.junta.firmamobile.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class NativeAfirmaSaveFlowTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var time = 0L

    private fun request() = AfirmaSaveInvocation(
        AfirmaSaveDetails.create("https://portal.example", null, mapOf("filename" to "receipt.pdf")),
        null, null, byteArrayOf(42), AfirmaSaveProtocol.LEGACY)

    private fun TestScope.flow(ledger: SavePickerLedger, await: suspend () -> Unit = {}) =
        NativeAfirmaSaveFlow(this, ContentResolverSaveDestination(context.contentResolver), ledger, await, SaveExecution(now = { time })) { true }

    private fun NativeAfirmaSaveFlow.offer(request: AfirmaSaveInvocation) =
        offer(request, { true }) { error("No relay expected") }

    @Test fun createDocumentUsesExactMimeAndTitleAndOnlySuccessfulResult() {
        val contract = AfirmaSaveDocumentContract()
        for (type in listOf("application/pdf", "application/xml", "text/plain", "application/pkcs7-signature",
            "application/octet-stream")) {
            val intent = contract.createIntent(context, SavePickerInput("receipt", type))
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
            assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
            assertEquals(type, intent.type)
            assertEquals("receipt", intent.getStringExtra(Intent.EXTRA_TITLE))
        }
        val uri = Uri.parse("content://fixture/receipt")
        val result = Intent().setData(uri)
        assertEquals(uri, contract.parseResult(Activity.RESULT_OK, result))
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, result))
    }

    @Test fun rotationRetainsOnlyTokenAndLatePickerCannotBeReassigned() = runTest {
        val marker = mutableStateOf<String?>(null)
        val ledger = SavePickerLedger(marker)
        val old = flow(ledger)
        val first = request()
        assertTrue(old.offer(first))
        assertNotNull(old.beginPicker(old.pending!!))
        val persisted = marker.value
        assertTrue(persisted!!.startsWith("picker:"))
        assertFalse(persisted.contains("receipt"))
        ledger.invalidateOwner()
        assertTrue(runCatching { first.takePayload() }.isFailure)
        val restoredLedger = SavePickerLedger(mutableStateOf<String?>(null))
        restoredLedger.restore(persisted)
        val restored = flow(restoredLedger)
        val second = request()
        assertFalse(restored.offer(second))
        assertTrue(runCatching { second.takePayload() }.isFailure)
        restoredLedger.deliver(Uri.parse("content://fixture/receipt"))
        assertTrue(restoredLedger.interrupted)
        assertNull(restored.pending)
        restoredLedger.dismissInterrupted()
        assertFalse(restored.hasPending)
        assertTrue(restored.offer(request()))
        restored.invalidate()
    }

    @Test fun pickerStopIsExpectedButExpiryAndNavigationLeaveTombstones() = runTest {
        for (expire in listOf(false, true)) {
            time = 0L
            val ledger = SavePickerLedger(mutableStateOf(null))
            val flow = flow(ledger)
            val save = request()
            assertTrue(flow.offer(save))
            assertNotNull(flow.beginPicker(flow.pending!!))
            flow.onBackground(expectedReturn = true)
            assertEquals(SavePhase.PICKING, flow.pending!!.phase)
            if (expire) { time = 300_001; flow.tick() } else flow.invalidate()
            assertTrue(runCatching { save.takePayload() }.isFailure)
            assertTrue(flow.hasPending)
            assertFalse(ledger.interrupted)
            ledger.deliver(null)
            assertTrue(ledger.interrupted)
            ledger.dismissInterrupted()
            assertFalse(flow.hasPending)
        }
    }

    @Test fun stopDuringPendingWriteProducesNoticeAndRotationPreservesIt() = runTest {
        val resume = CompletableDeferred<Unit>()
        val marker = mutableStateOf<String?>(null)
        val ledger = SavePickerLedger(marker)
        val flow = flow(ledger) { resume.await() }
        val save = request()
        assertTrue(flow.offer(save))
        flow.beginPicker(flow.pending!!)
        ledger.deliver(Uri.parse("content://fixture/receipt"))
        runCurrent()
        assertEquals(SavePhase.WORKING, flow.pending!!.phase)
        flow.onBackground(expectedReturn = true)
        assertTrue(ledger.interrupted)
        assertTrue(runCatching { save.takePayload() }.isFailure)
        val restored = SavePickerLedger(mutableStateOf<String?>(null))
        restored.restore(marker.value)
        assertTrue(restored.interrupted)
        resume.complete(Unit)
        runCurrent()
        assertTrue(ledger.interrupted)
    }

    @Test fun activityWideLedgerDoesNotGiveLatePickerToAnotherBrowser() = runTest {
        val ledger = SavePickerLedger(mutableStateOf(null))
        val original = flow(ledger)
        val replacement = flow(ledger)
        val first = request()
        assertTrue(original.offer(first))
        original.beginPicker(original.pending!!)
        original.invalidate()
        assertTrue(runCatching { first.takePayload() }.isFailure)
        val second = request()
        assertFalse(replacement.offer(second))
        assertTrue(runCatching { second.takePayload() }.isFailure)
        // Even a direct stale callback from another flow cannot consume the old result.
        replacement.pickerResult(null)
        assertTrue(ledger.outstanding)
        ledger.deliver(Uri.parse("content://fixture/late"))
        assertTrue(ledger.interrupted)
        assertNull(replacement.pending)
        ledger.dismissInterrupted()
        assertTrue(replacement.offer(request()))
        replacement.invalidate()
    }

    @Test fun relayExpectationIsReleasedExactlyOnceAfterCancellationOrInvalidation() = runTest {
        for (complete in listOf(false, true)) {
            val ledger = SavePickerLedger(mutableStateOf(null))
            val flow = flow(ledger)
            var released = 0
            assertTrue(flow.offer(request(), { true }, onRelease = { released++ }) { error("No relay") })
            if (complete) {
                flow.cancelReview(checkNotNull(flow.pending))
                runCurrent()
                assertEquals(1, released)
            }
            flow.invalidate()
            flow.invalidate()
            assertEquals(1, released)
        }
    }

    @Test fun livePickerCancellationIsReportedAsCancellationNotInterruption() = runTest {
        val ledger = SavePickerLedger(mutableStateOf(null))
        val flow = flow(ledger)
        val save = request()
        assertTrue(flow.offer(save))
        flow.beginPicker(flow.pending!!)
        ledger.deliver(null)
        runCurrent()
        assertEquals(SavePhase.FINISHED, flow.pending!!.phase)
        assertEquals(AfirmaSaveOutcome.CANCELLED, flow.pending!!.outcome)
        assertFalse(ledger.interrupted)
        assertTrue(runCatching { save.takePayload() }.isFailure)
        flow.invalidate()
        assertFalse(flow.hasPending)
    }

    @Test fun pickerLaunchFailureRollsBackLedgerAndAllowsSubsequentSave() = runTest {
        val failures = listOf<RuntimeException>(
            ActivityNotFoundException("No document picker"),
            SecurityException("Picker blocked"),
            IllegalStateException("Launcher unregistered"),
        )
        for (failure in failures) {
            val ledger = SavePickerLedger(mutableStateOf(null))
            val flow = flow(ledger)
            val save = request()
            assertTrue(flow.offer(save))
            val pending = checkNotNull(flow.pending)
            assertFalse(flow.launchPicker(pending) { throw failure })
            runCurrent()
            assertEquals(SavePhase.FINISHED, pending.phase)
            assertEquals(AfirmaSaveOutcome.FAILED, pending.outcome)
            assertFalse(ledger.busy)
            assertFalse(ledger.outstanding)
            assertFalse(ledger.interrupted)
            assertTrue(runCatching { save.takePayload() }.isFailure)
            flow.invalidate()
            assertFalse(flow.hasPending)
            val next = request()
            assertTrue(flow.offer(next))
            flow.invalidate()
        }
    }

    @Test fun pickerLaunchReturnsFalseWhenCallerWrapperReportsFailureDirectly() = runTest {
        val ledger = SavePickerLedger(mutableStateOf(null))
        val flow = flow(ledger)
        val save = request()
        assertTrue(flow.offer(save))
        val pending = checkNotNull(flow.pending)
        val launched = flow.launchPicker(pending) {
            // Mirrors BrowserScreen wrapper catching launch failure and calling pickerResult directly.
            flow.pickerResult(null, failed = true)
        }
        assertFalse(launched)
        runCurrent()
        assertEquals(SavePhase.FINISHED, pending.phase)
        assertEquals(AfirmaSaveOutcome.FAILED, pending.outcome)
        assertFalse(ledger.busy)
        assertFalse(ledger.outstanding)
        assertFalse(ledger.interrupted)
        flow.invalidate()
        assertFalse(flow.hasPending)
    }
}
