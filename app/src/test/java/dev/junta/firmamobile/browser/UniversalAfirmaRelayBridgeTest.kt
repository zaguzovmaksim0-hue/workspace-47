package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.servlet.AfirmaRelayStore
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaServletMetadata
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.AfirmaServletTransport
import dev.junta.firmamobile.afirma.servlet.RelayResultTransport
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
// Transport operations are faked here; host Conscrypt is outside this protocol test.
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class UniversalAfirmaRelayBridgeTest {
    private var epoch = 1L
    private val operations = FakeRelayOperations()
    private val handler = UniversalAfirmaRelayHandler(operations) { epoch }

    @Test
    fun queuedPutAndGetCannotAcquireReloadedDocumentEpoch() = runTest {
        val gate = NativeAfirmaDocumentGate<Any>()
        val owner = Any()
        val old = "0123456789abcdef0123456789abcdef"
        val fresh = "abcdef0123456789abcdef0123456789"
        assertTrue(gate.commit(gate.probe(), owner, epoch, JSONObject.quote(old)))
        val queued = listOf(putMessage("old-data"), getMessage()).map {
            JSONObject(it).put("documentId", old).toString()
        }
        val pendingProbe = gate.probe()
        gate.invalidate()
        epoch++
        assertFalse(gate.commit(pendingProbe, owner, epoch, JSONObject.quote(old)))
        assertFalse(gate.commit(gate.probe(), owner, epoch, JSONObject.quote(old)))
        suspend fun deliver(raw: String) = handler.handle(
            raw, PAGE_ORIGIN, true, PAGE_URL, RelayDocumentAdmission(epoch) { gate.matches(owner, epoch, it) },
        )
        queued.forEach { assertNull(deliver(it)) }
        assertTrue(gate.commit(gate.probe(), owner, epoch, JSONObject.quote(fresh)))
        queued.forEach { assertNull(deliver(it)) }
        assertFalse(operations.markBlockedCalled)
        assertFalse(operations.putUploadCalled)
        assertEquals(0, operations.pollCalls)
        assertTrue(deliver(JSONObject(putMessage("new-data")).put("documentId", fresh).toString()) != null)
        assertTrue(deliver(JSONObject(getMessage()).put("documentId", fresh).toString()) != null)
        assertEquals("new-data", operations.uploadData)
        assertEquals(1, operations.pollCalls)
    }

    @Test
    fun rejectedPreparedOperationWithdrawsOnlyItsOwnExpectation() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        val invocation = resultInvocation()
        val session = invocation.sessionId
        val operation = prepareRelayOperation(store, scope, invocation)
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, session))
        operation.close()
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, session))
        assertTrue(store.expectResult(scope, session))
        operation.close()
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, session))
    }

    @Test
    fun delayedOldEpochInvalidationPreservesNewDocumentRelayState() = runTest {
        val store = AfirmaRelayStore()
        val retired = AfirmaRelayStore.Scope(1L, PAGE_ORIGIN)
        val current = AfirmaRelayStore.Scope(2L, PAGE_ORIGIN)
        assertTrue(store.markBlocked(retired, SERVLET))
        assertTrue(store.expectResult(retired, "old"))
        assertTrue(store.markBlocked(current, SERVLET))
        assertTrue(store.expectResult(current, "new"))
        store.invalidate(1L)
        assertFalse(store.markBlocked(retired, SERVLET))
        assertFalse(store.expectResult(retired, "old"))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(retired, "old"))
        assertTrue(store.isBlocked(current, SERVLET))
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(current, "new"))
    }

    @Test
    fun rejectsNonMainFramesWithoutMarkingServlet() = runTest {
        assertNull(handler.handle(checkMessage(), PAGE_ORIGIN, false, PAGE_URL, epoch))
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun rejectsNonHttpsSourceOriginsWithoutMarkingServlet() = runTest {
        assertNull(handler.handle(checkMessage(), "http://page.example", true, PAGE_URL, epoch))
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun rejectsForeignSourceOriginsWithoutMarkingServlet() = runTest {
        assertNull(handler.handle(checkMessage(), "https://other.example", true, PAGE_URL, epoch))
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun rejectsOversizedMessagesWithoutMarkingServlet() = runTest {
        // Whitespace keeps the JSON/protocol shape valid, isolating the size guard.
        val message = checkMessage() + " ".repeat(NativeAfirmaLimits.RELAY_MESSAGE_BYTES)
        assertNull(handler.handle(message, PAGE_ORIGIN, true, PAGE_URL, epoch))
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun rejectsMalformedAndProtocolInvalidMessages() = runTest {
        listOf(
            "not-json",
            "[]",
            "{\"v\":2,\"rid\":1,\"op\":\"check\",\"servlet\":\"$SERVLET\"}",
            "{\"v\":1,\"rid\":0,\"op\":\"check\",\"servlet\":\"$SERVLET\"}",
            "{\"v\":1,\"rid\":1,\"op\":\"delete\",\"servlet\":\"$SERVLET\"}",
            "{\"v\":1,\"rid\":1,\"op\":\"check\",\"servlet\":\"http://servlet.example\"}",
            "{\"v\":1,\"rid\":1,\"op\":\"check\",\"servlet\":\"https://servlet.example/path\"}",
            "{\"v\":1,\"rid\":1,\"op\":\"get\",\"servlet\":\"$SERVLET\",\"id\":\"bad id\"}",
            "{\"v\":1,\"rid\":1,\"op\":\"put\",\"servlet\":\"$SERVLET\",\"id\":\"file-1\"}",
        ).forEach { message ->
            assertNull(handler.handle(message, PAGE_ORIGIN, true, PAGE_URL, epoch))
        }
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun checkMarksServletAndRepliesOk() = runTest {
        val reply = JSONObject(handler.handle(checkMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertTrue(operations.markBlockedCalled)
        assertEquals(1L, reply.getLong("rid"))
        assertEquals(1, reply.getInt("v"))
        assertEquals("ok", reply.getString("status"))
        assertFalse(reply.has("text"))
    }

    @Test
    fun getReturnsReadyWaitAndPass() = runTest {
        operations.nextPollResult = AfirmaRelayStore.PollResult.Ready("signature-result")
        val ready = JSONObject(handler.handle(getMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertEquals("ready", ready.getString("status"))
        assertEquals("signature-result", ready.getString("text"))

        operations.nextPollResult = AfirmaRelayStore.PollResult.Wait
        val waiting = JSONObject(handler.handle(getMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertEquals("wait", waiting.getString("status"))
        assertFalse(waiting.has("text"))

        operations.nextPollResult = AfirmaRelayStore.PollResult.Pass
        val passed = JSONObject(handler.handle(getMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertEquals("pass", passed.getString("status"))
        assertFalse(passed.has("text"))
    }

    @Test
    fun putStoresUploadAndRepliesOk() = runTest {
        val reply = JSONObject(handler.handle(putMessage("upload"), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertTrue(operations.putUploadCalled)
        assertEquals("upload", operations.uploadData)
        assertEquals("ok", reply.getString("status"))
    }

    @Test
    fun oversizedPutRepliesPassWithoutCallingPutUpload() = runTest {
        val oversized = "x".repeat(dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits.RETRIEVAL_WIRE_BYTES + 1)
        val reply = JSONObject(handler.handle(putMessage(oversized), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
        assertTrue(operations.markBlockedCalled)
        assertFalse(operations.putUploadCalled)
        assertEquals("pass", reply.getString("status"))
    }

    @Test
    fun epochChangeDuringProcessingPreventsReply() = runTest {
        operations.onMarkBlocked = { epoch += 1 }
        assertNull(handler.handle(checkMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch))
        assertTrue(operations.markBlockedCalled)
    }

    @Test
    fun epochChangeBeforeProcessingPreventsReply() = runTest {
        val receivedEpoch = epoch
        epoch += 1
        assertNull(handler.handle(checkMessage(), PAGE_ORIGIN, true, PAGE_URL, receivedEpoch))
        assertFalse(operations.markBlockedCalled)
    }

    @Test
    fun blockedServletRegistersResultBeforeReturningRelayTransport() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        resultInvocation().use { invocation ->
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId))
            val transport = prepareRelayResultTransport(store, scope, invocation)
            assertTrue(transport is RelayResultTransport)
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, invocation.sessionId))
        }
    }

    @Test
    fun unblockedServletDoesNotRegisterResult() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, "https://other.example"))
        resultInvocation().use { invocation ->
            val transport = prepareRelayResultTransport(store, scope, invocation)
            assertTrue(transport is RelayResultTransport)
            assertFalse(store.isBlocked(scope, SERVLET))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId))
        }
    }

    @Test
    fun missingScopeReturnsServletTransportWithoutChangingStore() = runTest {
        var clockReads = 0
        val store = AfirmaRelayStore(clock = { clockReads++; 0L })
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        assertTrue(store.expectResult(scope, "existing-session"))
        assertTrue(store.putUpload(scope, "existing-file", "upload"))
        clockReads = 0
        resultInvocation().use { invocation ->
            val transport = prepareRelayResultTransport(store, null, invocation)
            assertTrue(transport is AfirmaServletTransport)
            assertEquals(0, clockReads)
            assertTrue(store.isBlocked(scope, SERVLET))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId))
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, "existing-session"))
            assertEquals("upload", store.takeUpload(scope, "existing-file"))
        }
    }

    private fun resultInvocation() = AfirmaServletInvocation(
        AfirmaServletMetadata(
            operation = AfirmaServletOperation.SIGN,
            sourceOrigin = PAGE_ORIGIN,
            storageUrl = URI("$SERVLET/put"),
            sessionId = "session-1",
            key = null,
            algorithm = null,
            detached = false,
        ),
        byteArrayOf(1),
    )

    private fun checkMessage(): String =
        "{\"v\":1,\"rid\":1,\"op\":\"check\",\"servlet\":\"$SERVLET\"}"

    private fun getMessage(): String =
        "{\"v\":1,\"rid\":2,\"op\":\"get\",\"servlet\":\"$SERVLET\",\"id\":\"session-1\"}"

    private fun putMessage(data: String): String =
        "{\"v\":1,\"rid\":3,\"op\":\"put\",\"servlet\":\"$SERVLET\",\"id\":\"file-1\"," +
            "\"dat\":\"$data\"}"

    private class FakeRelayOperations : UniversalAfirmaRelayOperations {
        var markBlockedCalled = false
        var putUploadCalled = false
        var pollCalls = 0
        var uploadData: String? = null
        var nextPollResult: AfirmaRelayStore.PollResult = AfirmaRelayStore.PollResult.Pass
        var onMarkBlocked: () -> Unit = {}

        override suspend fun markBlocked(
            scope: AfirmaRelayStore.Scope,
            servletOrigin: String,
        ): Boolean {
            markBlockedCalled = true
            onMarkBlocked()
            return true
        }

        override suspend fun poll(
            scope: AfirmaRelayStore.Scope,
            sessionId: String,
        ): AfirmaRelayStore.PollResult {
            pollCalls++
            return nextPollResult
        }

        override suspend fun putUpload(
            scope: AfirmaRelayStore.Scope,
            fileId: String,
            data: String,
        ): Boolean {
            putUploadCalled = true
            uploadData = data
            return true
        }
    }

    private companion object {
        const val PAGE_URL = "https://page.example/path"
        const val PAGE_ORIGIN = "https://page.example"
        const val SERVLET = "https://servlet.example"
    }
}
