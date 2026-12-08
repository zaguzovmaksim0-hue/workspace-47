package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.browser.BrowserExternalReturnLease
import dev.junta.firmamobile.browser.BrowserPopupStack
import dev.junta.firmamobile.browser.MAX_POPUP_DEPTH
import dev.junta.firmamobile.browser.PopupOwnerLease
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NestedPopupDownloadProvenanceTest {
    private class Frame(val parent: Frame?, val stack: BrowserPopupStack, var epoch: Long) {
        val owner = Any()
        val lease = PopupOwnerLease<Any>({ candidate, current ->
            candidate === owner && current == epoch
        }) { 0L }
        val record = PopupDownloadProvenance<Any>(ORIGIN, epoch) { 0L }
        var token: UUID? = null

        fun open(child: Frame): Boolean {
            val reservation = checkNotNull(lease.reserve(owner, epoch))
            val pushed = stack.push(token, reservation) {
                lease.release(reservation)
                child.record.invalidate()
            }
            if (!pushed) {
                lease.release(reservation)
                child.record.invalidate()
                return false
            }
            child.token = reservation
            return true
        }

        fun attach(child: Frame, accepted: Boolean): Boolean {
            val reservation = checkNotNull(child.token)
            if (!accepted || !lease.canAttach(reservation)) {
                stack.remove(reservation)
                return false
            }
            assertTrue(child.record.bind(child.owner))
            assertTrue(lease.markAttached(reservation))
            return true
        }

        fun observedReceipt() = record.intercept(owner, TARGET, "GET", false)

        fun consume(): String? {
            val opener = checkNotNull(parent)
            val reservation = checkNotNull(token)
            val openerEpoch = opener.epoch.takeIf { opener.lease.isCurrent(reservation) && stack.isTop(reservation) }
            return record.consume(owner, openerEpoch, TARGET)
        }
    }

    private fun tree(depth: Int): List<Frame> {
        val stack = BrowserPopupStack()
        val frames = mutableListOf(Frame(null, stack, 17))
        repeat(depth) {
            val parent = frames.last()
            val child = Frame(parent, stack, parent.epoch)
            assertTrue(parent.open(child))
            assertTrue(parent.attach(child, accepted = true))
            frames += child
        }
        return frames
    }

    @Test
    fun ancestorCloseRevokesAllDescendantRecordsBeforeAnyReuse() {
        for (depth in 2..MAX_POPUP_DEPTH) {
            for (ancestor in 1 until depth) {
                val frames = tree(depth)
                frames.drop(1).forEach(Frame::observedReceipt)
                assertTrue(frames[0].stack.remove(checkNotNull(frames[ancestor].token)))
                frames.drop(ancestor).forEach {
                    assertNull(it.consume())
                    assertFalse(it.record.bind(it.owner))
                }
            }
        }
    }

    @Test
    fun failedNestedHandoffRetiresReservationAndCannotRebindOrConsume() {
        val frames = tree(1)
        val opener = frames.last()
        val child = Frame(opener, opener.stack, opener.epoch)
        assertTrue(opener.open(child))
        assertFalse(opener.attach(child, accepted = false))
        assertFalse(opener.lease.hasWindow)
        assertTrue(opener.stack.isTop(opener.token))
        child.observedReceipt()
        assertNull(child.consume())
        assertFalse(child.record.bind(child.owner))
    }

    @Test
    fun fullStackRejectsHandoffWithoutLeavingAReservationOrProvenance() {
        val opener = tree(MAX_POPUP_DEPTH).last()
        val child = Frame(opener, opener.stack, opener.epoch)
        assertFalse(opener.open(child))
        assertFalse(opener.lease.hasWindow)
        assertTrue(opener.stack.isTop(opener.token))
        assertNull(child.token)
        assertFalse(child.record.bind(child.owner))
    }

    @Test
    fun openerNavigationInvalidatesChildEpochEvenAtSameOrigin() {
        val child = tree(2).last()
        child.observedReceipt()
        checkNotNull(child.parent).epoch++
        assertNull(child.consume())
        assertFalse(child.record.bind(child.owner))
    }

    @Test
    fun crossOriginTransitionRevokesNestedReceiptEvenAfterReturningToOpenerOrigin() {
        val child = tree(2).last()
        child.observedReceipt()
        child.record.observe(child.owner, "https://other.synthetic.example/receipt", "GET", true)
        child.record.observe(child.owner, TARGET, "GET", true)
        assertNull(child.consume())
        assertFalse(child.record.bind(child.owner))
    }

    @Test
    fun seededNestedReturnRetainsOnlyExactLiveTreeAndConsumesOneReceipt() {
        val random = Random(0x68209)
        repeat(256) {
            val depth = random.nextInt(2, MAX_POPUP_DEPTH + 1)
            val frames = tree(depth)
            val child = frames.last()
            val stack = child.stack
            child.observedReceipt()
            val lease = BrowserExternalReturnLease<Any> { 0L }
            val launch = random.nextBoolean()
            if (launch) lease.begin(child.owner, child.epoch)
            var departureCalls = 0
            var returnCalls = 0
            frames.shuffled(random).forEach { frame ->
                val expected = stack.externalReturn.onStop {
                    departureCalls++
                    lease.markDeparture(child.owner, child.epoch)
                }
                if (!expected) {
                    frame.record.invalidate()
                    if (frame.parent == null) stack.clear()
                }
                assertEquals(launch, expected)
            }
            frames.shuffled(random).forEach {
                assertEquals(launch, stack.externalReturn.onStart {
                    returnCalls++
                    lease.consume(child.owner, child.epoch)
                })
            }
            assertEquals(1, departureCalls)
            assertEquals(if (launch) 1 else 0, returnCalls)
            assertEquals(if (launch) ORIGIN else null, child.consume())
            assertNull(child.consume())
        }
    }

    private companion object {
        const val ORIGIN = "https://sede.synthetic.example"
        const val TARGET = "$ORIGIN/justificante.pdf"
    }
}
