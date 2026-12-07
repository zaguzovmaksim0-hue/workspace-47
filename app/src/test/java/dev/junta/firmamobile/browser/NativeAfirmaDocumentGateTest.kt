package dev.junta.firmamobile.browser

import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAfirmaDocumentGateTest {
    @Test
    fun duplicateProbeKeepsConfirmationWithoutACallback() {
        val gate = NativeAfirmaDocumentGate<Any>()
        val owner = Any()
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        val delayed = gate.probe()
        assertTrue(gate.matches(owner, EPOCH, NONCE))
        // Same state as evaluateJavascript throwing or dropping its callback.
        gate.probe()
        assertTrue(gate.matches(owner, EPOCH, NONCE))
        assertFalse(gate.commit(delayed, owner, EPOCH, quoted(OTHER_NONCE)))
        assertTrue(gate.matches(owner, EPOCH, NONCE))
    }

    @Test
    fun latestMismatchRevokesWithoutAllowingSubstitution() {
        val owner = Any()
        val otherOwner = Any()
        val gate = NativeAfirmaDocumentGate<Any>()
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        assertFalse(gate.commit(gate.probe(), otherOwner, EPOCH, quoted(NONCE)))
        assertFalse(gate.isReady(owner, EPOCH))
        assertFalse(gate.isReady(otherOwner, EPOCH))
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        assertFalse(gate.commit(gate.probe(), owner, EPOCH + 1, quoted(NONCE)))
        assertFalse(gate.isReady(owner, EPOCH))
        assertFalse(gate.isReady(owner, EPOCH + 1))
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        assertFalse(gate.commit(gate.probe(), owner, EPOCH, quoted(OTHER_NONCE)))
        assertFalse(gate.matches(owner, EPOCH, NONCE))
        assertFalse(gate.commit(gate.probe(), owner, EPOCH, quoted(OTHER_NONCE)))
        assertFalse(gate.matches(owner, EPOCH, OTHER_NONCE))
    }

    @Test
    fun invalidCallbackFailsClosedAndInvalidationRejectsPendingAndRetiredBindings() {
        val gate = NativeAfirmaDocumentGate<Any>()
        val owner = Any()
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        assertFalse(gate.commit(gate.probe(), owner, EPOCH, null))
        assertFalse(gate.isReady(owner, EPOCH))
        assertTrue(gate.commit(gate.probe(), owner, EPOCH, quoted(NONCE)))
        val pending = gate.probe()
        gate.invalidate()
        assertFalse(gate.matches(owner, EPOCH, NONCE))
        assertFalse(gate.commit(pending, owner, EPOCH, quoted(NONCE)))
        assertFalse(gate.commit(gate.probe(), owner, EPOCH + 1, quoted(NONCE)))
        assertTrue(gate.commit(gate.probe(), owner, EPOCH + 1, quoted(OTHER_NONCE)))
        assertTrue(gate.matches(owner, EPOCH + 1, OTHER_NONCE))
    }

    @Test
    fun seededProbeReorderingPreservesOnlyTheConfirmedBinding() {
        val random = Random(470582)
        repeat(64) {
            val owner = Any()
            val gate = NativeAfirmaDocumentGate<Any>()
            val epoch = random.nextLong(1, Long.MAX_VALUE - 1)
            val nonce = UUID(random.nextLong(), random.nextLong()).toString().replace("-", "")
            val other = nonce.reversed().takeUnless { it == nonce } ?: OTHER_NONCE
            assertTrue(gate.commit(gate.probe(), owner, epoch, quoted(nonce)))
            val stale = List(random.nextInt(2, 9)) {
                gate.probe().also { assertTrue(gate.matches(owner, epoch, nonce)) }
            }
            val latest = gate.probe()
            stale.shuffled(random).forEach { token ->
                assertFalse(gate.commit(token, owner, epoch, quoted(other)))
                assertTrue(gate.matches(owner, epoch, nonce))
                assertFalse(gate.matches(owner, epoch, other))
            }
            assertTrue(gate.commit(latest, owner, epoch, quoted(nonce)))
            assertFalse(gate.commit(latest, owner, epoch, quoted(other)))
            assertTrue(gate.matches(owner, epoch, nonce))
            assertFalse(gate.commit(gate.probe(), owner, epoch, quoted(other)))
            assertFalse(gate.isReady(owner, epoch))
            gate.invalidate()
            assertFalse(gate.matches(owner, epoch, nonce))
            assertTrue(gate.commit(gate.probe(), owner, epoch + 1, quoted(other)))
        }
    }

    private fun quoted(nonce: String): String = "\"$nonce\""

    private companion object {
        const val EPOCH = 7L
        const val NONCE = "0123456789abcdef0123456789abcdef"
        const val OTHER_NONCE = "fedcba9876543210fedcba9876543210"
    }
}
