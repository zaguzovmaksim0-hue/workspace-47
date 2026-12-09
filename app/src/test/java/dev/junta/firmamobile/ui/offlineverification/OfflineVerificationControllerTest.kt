package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineVerificationControllerTest {
    @Test
    fun selectionDoesNotReadOrVerifyUntilExplicitActionAndOwnedBytesAreCleared() = runTest {
        val source = SyntheticOfflineDocument(byteArrayOf(7, 8, 9))
        var calls = 0
        var snapshot: ByteArray? = null
        val controller = OfflineVerificationController(this, StandardTestDispatcher(testScheduler)) { cms, original ->
            calls++
            snapshot = cms
            assertNull(original)
            assertEquals(7.toByte(), cms[0])
            OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
        }
        val token = controller.beginSelection(OfflineInputKind.CMS)!!
        controller.completeSelection(token, source)
        advanceUntilIdle()
        assertEquals(0, source.opens)
        assertEquals(0, calls)
        assertTrue(controller.state.value.canVerify)
        assertNull(controller.state.value.outcome)

        controller.verify()
        advanceUntilIdle()

        assertEquals(1, calls)
        assertEquals(OfflineVerificationOutcome.VERIFIED, controller.state.value.outcome)
        assertEquals(1, controller.state.value.verifiedSigners)
        assertFalse(controller.state.value.busy)
        assertTrue(snapshot!!.all { it == 0.toByte() })
        assertEquals(1, source.closes)
        assertTrue(source.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        controller.close()
    }

    @Test
    fun seededTransactionalReplacementsPreserveCommittedInputsAndRejectStaleTickets() = runTest {
        val random = Random(1504)
        val observed = mutableListOf<Pair<Int, Int?>>()
        val controller = OfflineVerificationController(this, StandardTestDispatcher(testScheduler)) { cms, original ->
            observed.add(cms.last().toInt() to original?.get(0)?.toInt())
            OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
        }
        var cms: Int? = null
        var original: Int? = null
        repeat(120) {
            val kind = OfflineInputKind.entries.random(random)
            val before = controller.state.value
            val stale = controller.beginSelection(kind)!!
            val current = controller.beginSelection(kind)!!
            assertEquals(before.copy(picking = kind), controller.state.value)
            assertFalse(controller.state.value.canVerify)
            val count = observed.size
            controller.verify()
            controller.completeSelection(stale, SyntheticOfflineDocument(byteArrayOf(99)))
            assertFalse(controller.selectionFailed(stale))
            advanceUntilIdle()
            assertEquals(count, observed.size)
            assertEquals(before.copy(picking = kind), controller.state.value)

            val replacement = random.nextInt(1, 90)
            val source = if (kind == OfflineInputKind.CMS) {
                syntheticCms(replacement)
            } else {
                SyntheticOfflineDocument(byteArrayOf(replacement.toByte()))
            }
            when (random.nextInt(6)) {
                0 -> controller.completeSelection(current, null)
                1 -> assertTrue(controller.selectionFailed(current))
                2, 3 -> {
                    controller.completeSelection(current, source)
                    if (kind == OfflineInputKind.CMS) cms = replacement else original = replacement
                    assertNull(controller.state.value.outcome)
                }
                4 -> {
                    controller.clearOriginal()
                    original = null
                    assertNull(controller.state.value.outcome)
                }
                else -> {
                    controller.cancel()
                    cms = null
                    original = null
                    assertEquals(OfflineVerificationState(), controller.state.value)
                }
            }
            val committed = controller.state.value
            controller.completeSelection(current, source)
            assertFalse(controller.selectionFailed(current))
            assertEquals(committed, controller.state.value)
            assertEquals(cms != null, committed.cmsSelected)
            assertEquals(original != null, committed.originalSelected)
            assertEquals(cms != null, committed.canVerify)
            assertNull(committed.picking)
            advanceUntilIdle()
            assertEquals(count, observed.size)
            assertEquals(0, source.opens)

            controller.verify()
            advanceUntilIdle()
            if (cms != null) {
                assertEquals(count + 1, observed.size)
                assertEquals(cms to original, observed.last())
                assertEquals(OfflineVerificationOutcome.VERIFIED, controller.state.value.outcome)
            } else {
                assertEquals(count, observed.size)
            }
        }
        controller.close()
    }

    @Test
    fun clearingOriginalRevokesPendingPickerAndVerdictEvenWithoutCommittedOriginal() = runTest {
        val observed = mutableListOf<Pair<Int, Int?>>()
        val controller = OfflineVerificationController(this, StandardTestDispatcher(testScheduler)) { cms, original ->
            observed.add(cms.last().toInt() to original?.first()?.toInt())
            OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
        }
        // Seed 1504 commits value 60 on iteration 41: a bare '<' would select the XML path.
        controller.completeSelection(controller.beginSelection(OfflineInputKind.CMS)!!, syntheticCms(60))
        for (hasOriginal in listOf(false, true)) {
            for (kind in OfflineInputKind.entries) {
                if (hasOriginal) {
                    controller.completeSelection(
                        controller.beginSelection(OfflineInputKind.ORIGINAL)!!,
                        SyntheticOfflineDocument(byteArrayOf(7)),
                    )
                }
                controller.verify()
                advanceUntilIdle()
                assertEquals(60 to (if (hasOriginal) 7 else null), observed.last())
                assertEquals(OfflineVerificationOutcome.VERIFIED, controller.state.value.outcome)
                val pending = controller.beginSelection(kind)!!
                controller.clearOriginal()
                assertEquals(OfflineVerificationState(cmsSelected = true), controller.state.value)
                val rejected = syntheticCms(99)
                controller.completeSelection(pending, rejected)
                assertFalse(controller.selectionFailed(pending))
                assertEquals(OfflineVerificationState(cmsSelected = true), controller.state.value)
                controller.verify()
                advanceUntilIdle()
                assertEquals(60 to null, observed.last())
                assertEquals(OfflineVerificationOutcome.VERIFIED, controller.state.value.outcome)
                assertEquals(0, rejected.opens)
            }
        }
        assertEquals(8, observed.size)
        controller.close()
    }

    // A DER sequence containing an integer, not a bare random byte that could look like XML.
    // The injected CMS verifier observes the payload; real format routing remains exercised.
    private fun syntheticCms(value: Int) = SyntheticOfflineDocument(
        byteArrayOf(0x30, 0x03, 0x02, 0x01, value.toByte()),
    )

    @Test
    fun cancelledOrFailedReplacementRetainsPriorVerdictAndBothFiles() = runTest {
        val controller = OfflineVerificationController(this, StandardTestDispatcher(testScheduler)) { _, _ ->
            OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
        }
        for (kind in OfflineInputKind.entries) {
            controller.completeSelection(
                controller.beginSelection(kind)!!, SyntheticOfflineDocument(byteArrayOf(1)),
            )
        }
        controller.verify()
        advanceUntilIdle()
        val verified = controller.state.value
        assertEquals(OfflineVerificationOutcome.VERIFIED, verified.outcome)
        for (kind in OfflineInputKind.entries) {
            controller.completeSelection(controller.beginSelection(kind)!!, null)
            assertEquals(verified, controller.state.value)
            assertTrue(controller.selectionFailed(controller.beginSelection(kind)!!))
            assertEquals(verified, controller.state.value)
        }
        controller.close()
    }
}

internal class SyntheticOfflineDocument(
    private val bytes: ByteArray,
    private val size: Long? = bytes.size.toLong(),
    private val openedSize: Long? = null,
    private val beforeRead: () -> Unit = {},
) : OfflineDocumentSource {
    var opens = 0
    var closes = 0
    val buffers = mutableListOf<ByteArray>()
    override fun declaredSize(): Long? = size
    override fun open(): OfflineOpenedDocument {
        opens++
        return OfflineOpenedDocument(openedSize, object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                buffers.add(buffer)
                beforeRead()
                return super.read(buffer, offset, length)
            }
            override fun close() { closes++; super.close() }
        })
    }
}
