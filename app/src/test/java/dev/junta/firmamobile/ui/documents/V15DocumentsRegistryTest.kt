package dev.junta.firmamobile.ui.documents

import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignRequest
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V15DocumentsRegistryTest {
    @Test
    fun everyActionHasExactlyOneEntryPoint() {
        val ids = DocumentToolRegistry.groups.flatMap { it.actions } + DocumentToolRegistry.verification
        assertEquals(DocumentAction.entries.toSet(), ids.toSet())
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(2, DocumentToolRegistry.groups.size)
    }

    @Test
    fun pendingShareIsSingleUseCannotBeReplacedAndExpiresAtTheBoundary() {
        var now = 0L
        val slot = ShareSignAdmission(100L) { now }
        val random = Random(819)
        repeat(256) {
            val request = ShareSignRequest("content://provider/$it", "application/pdf")
            assertTrue(slot.launchPending(request) { true })
            val ticket = checkNotNull(slot.pending.value)
            assertFalse(slot.launchPending(request) { true })
            assertNull(slot.take(ticket + 1))
            val elapsed = random.nextLong(102L)
            now += elapsed
            assertEquals(request.takeIf { elapsed < 100 }, slot.take(ticket))
            assertNull(slot.take(ticket))
        }
        val request = ShareSignRequest("content://provider/test", "application/pdf")
        assertFalse(slot.launchPending(request) { false })
        assertNull(slot.pending.value)
        assertTrue(slot.launchPending(request) { true })
        now += 100
        assertNull(slot.take(checkNotNull(slot.pending.value)))
        assertFalse(request.toString().contains("content"))
    }
}
