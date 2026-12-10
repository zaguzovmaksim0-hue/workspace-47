package dev.junta.firmamobile.browser

import dev.junta.firmamobile.afirma.servlet.AfirmaRelayStore
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaServletMetadata
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.AfirmaServletTransport
import dev.junta.firmamobile.afirma.servlet.RelayResultTransport
import java.net.URI
import kotlinx.coroutines.CancellationException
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
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, session, SERVLET))
        operation.close()
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, session, SERVLET))
        assertTrue(store.expectResult(scope, session, SERVLET) != null)
        operation.close()
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, session, SERVLET))
    }


    @Test
    fun expiredPreparedOperationCloseCannotWithdrawReplacement() = runTest {
        var now = 0L
        val store = AfirmaRelayStore { now }
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        val invocation = resultInvocation()
        val session = invocation.sessionId
        val old = prepareRelayOperation(store, scope, invocation)
        now += 600_000_000_000L
        val replacement = checkNotNull(store.expectResult(scope, session, SERVLET))
        old.close()
        assertTrue(store.offerResult(replacement, "new", SERVLET) != null)
        assertEquals(AfirmaRelayStore.PollResult.Ready("new"), store.poll(scope, session, SERVLET))
    }

    @Test
    fun delayedOldEpochInvalidationPreservesNewDocumentRelayState() = runTest {
        val store = AfirmaRelayStore()
        val retired = AfirmaRelayStore.Scope(1L, PAGE_ORIGIN)
        val current = AfirmaRelayStore.Scope(2L, PAGE_ORIGIN)
        assertTrue(store.markBlocked(retired, SERVLET))
        assertTrue(store.expectResult(retired, "old", SERVLET) != null)
        assertTrue(store.markBlocked(current, SERVLET))
        assertTrue(store.expectResult(current, "new", SERVLET) != null)
        store.invalidate(1L)
        assertFalse(store.markBlocked(retired, SERVLET))
        assertTrue(store.expectResult(retired, "old", SERVLET) == null)
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(retired, "old", SERVLET))
        assertTrue(store.isBlocked(current, SERVLET))
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(current, "new", SERVLET))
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
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, SERVLET))
            val transport = prepareRelayResultTransport(store, scope, invocation)
            assertTrue(transport is RelayResultTransport)
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, invocation.sessionId, SERVLET))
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
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, SERVLET))
        }
    }

    @Test
    fun missingScopeReturnsServletTransportWithoutChangingStore() = runTest {
        var clockReads = 0
        val store = AfirmaRelayStore(clock = { clockReads++; 0L })
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        assertTrue(store.expectResult(scope, "existing-session", SERVLET) != null)
        assertTrue(store.putUpload(scope, "existing-file", "upload"))
        clockReads = 0
        resultInvocation().use { invocation ->
            val transport = prepareRelayResultTransport(store, null, invocation)
            assertTrue(transport is AfirmaServletTransport)
            assertEquals(0, clockReads)
            assertTrue(store.isBlocked(scope, SERVLET))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, SERVLET))
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, "existing-session", SERVLET))
            assertEquals("upload", store.takeUpload(scope, "existing-file"))
        }
    }

    @Test
    fun lateCorsBlockAfterPreparationStillDeliversThroughLocalRelay() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        val relayHandler = UniversalAfirmaRelayHandler(AfirmaRelayStoreOperations(store)) { epoch }
        resultInvocation().use { invocation ->
            lateinit var lease: AfirmaRelayStore.ReservationLease
            val transport = prepareRelayResultTransport(store, scope, invocation) { lease = it }
            assertFalse(store.isBlocked(scope, SERVLET))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, SERVLET))

            val waitReply = JSONObject(relayHandler.handle(getMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
            assertEquals("wait", waitReply.getString("status"))
            assertTrue(store.isBlocked(scope, SERVLET))

            val offer = store.offerResult(lease, "signed-payload", SERVLET)
            assertTrue(offer != null)
            val readyReply = JSONObject(relayHandler.handle(getMessage(), PAGE_ORIGIN, true, PAGE_URL, epoch)!!)
            assertEquals("ready", readyReply.getString("status"))
            assertEquals("signed-payload", readyReply.getString("text"))
            assertTrue(transport is RelayResultTransport)
        }
    }

    @Test
    fun crossServletPollCannotStealReservedSessionResultEvenWhenBothServletsAreBlocked() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        val otherServlet = "https://other-servlet.example"
        assertTrue(store.markBlocked(scope, SERVLET))
        assertTrue(store.markBlocked(scope, otherServlet))
        resultInvocation().use { invocation ->
            lateinit var lease: AfirmaRelayStore.ReservationLease
            prepareRelayResultTransport(store, scope, invocation) { lease = it }
            assertTrue(store.offerResult(lease, "secret-sig", otherServlet) == null)
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, otherServlet))
            assertTrue(store.offerResult(lease, "secret-sig", SERVLET) != null)
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, invocation.sessionId, otherServlet))
            assertEquals(
                AfirmaRelayStore.PollResult.Ready("secret-sig"),
                store.poll(scope, invocation.sessionId, SERVLET),
            )
        }
    }

    @Test
    fun seededRelayServletIsolationAndLateBlockPropertyHolds() = runTest {
        val random = kotlin.random.Random(202612085)
        repeat(40) { idx ->
            val store = AfirmaRelayStore()
            val scope = AfirmaRelayStore.Scope(epoch + idx, PAGE_ORIGIN)
            val ownerServlet = "https://owner-$idx.example"
            val foreignServlet = "https://foreign-$idx.example"
            val sessionId = "sess-$idx-${random.nextInt(1000)}"
            val blockBeforePrepare = random.nextBoolean()
            val blockForeign = random.nextBoolean()
            if (blockBeforePrepare) assertTrue(store.markBlocked(scope, ownerServlet))
            if (blockForeign) assertTrue(store.markBlocked(scope, foreignServlet))

            val lease = checkNotNull(store.expectResult(scope, sessionId, ownerServlet))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, sessionId, foreignServlet))
            if (!blockBeforePrepare) {
                assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, sessionId, ownerServlet))
                assertTrue(store.markBlocked(scope, ownerServlet))
            }
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, sessionId, ownerServlet))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, sessionId, foreignServlet))
            assertTrue(store.offerResult(lease, "sig-$idx", foreignServlet) == null)
            assertTrue(store.offerResult(lease, "sig-$idx", ownerServlet) != null)
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, sessionId, foreignServlet))
            assertEquals(
                AfirmaRelayStore.PollResult.Ready("sig-$idx"),
                store.poll(scope, sessionId, ownerServlet),
            )
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, sessionId, ownerServlet))
        }
    }

    @Test
    fun collidingPreparationDoesNotReceiveRelayTransportOrHijackExistingSession() = runTest {
        val store = AfirmaRelayStore()
        val scope = AfirmaRelayStore.Scope(epoch, PAGE_ORIGIN)
        assertTrue(store.markBlocked(scope, SERVLET))
        resultInvocation().use { first ->
            resultInvocation().use { duplicate ->
                var firstExpected = 0
                var duplicateExpected = 0
                val t1 = prepareRelayResultTransport(store, scope, first) { firstExpected++ }
                val t2 = prepareRelayResultTransport(store, scope, duplicate) { duplicateExpected++ }
                assertTrue(t1 is RelayResultTransport)
                assertTrue(t2 is AfirmaServletTransport)
                assertEquals(1, firstExpected)
                assertEquals(0, duplicateExpected)
                assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, first.sessionId, SERVLET))
            }
        }
    }

    @Test
    fun handlerRethrowsCancellationExceptionFromStoreOperations() = runTest {
        operations.onMarkBlocked = { throw CancellationException("cancelled") }
        val caught = runCatching {
            handler.handle(checkMessage(), PAGE_ORIGIN, isMainFrame = true, pageUrl = PAGE_URL, epoch = epoch)
        }.exceptionOrNull()
        assertTrue(caught is CancellationException)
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
            servletOrigin: String,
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
