package dev.junta.firmamobile.browser.download

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class Astra10DownloadTicketLifecycleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun prepareRevokeAndRepeatedRevokeNeverTouchTheFileOnMain() {
        val file = receipt()
        val plan = plan(file)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = checkNotNull(DocumentDownloadActivity.prepare(context, plan))
        assertTrue(file.operations.isEmpty())
        DocumentDownloadActivity.revoke(intent)
        DocumentDownloadActivity.revoke(intent)
        plan.discard()
        assertDeletedOnce(file)
        assertFalse(file.operations.contains(Looper.getMainLooper().thread))
    }

    @Test fun aClaimedTruncatedReceiptIsNeverReadyOrFetchable() {
        val file = receipt()
        val offered = plan(file)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = checkNotNull(DocumentDownloadActivity.prepare(context, offered))
        Files.write(file.toPath(), byteArrayOf())
        val store = DocumentDownloadTickets.store
        val token = checkNotNull(intent.getStringExtra("download-ticket"))
        val claimed = checkNotNull(store.claim(token))
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = DocumentDownloadModel.forActivity(claimed, context)
        try {
            assertFalse(model.beginPicker())
            assertTrue(file.inspected.await(5, TimeUnit.SECONDS))
            awaitExpiry(model)
            assertDeletedOnce(file)
            assertFalse(model.beginPicker())
            assertEquals(DocumentDownloadState.EXPIRED, model.state)
            assertFalse(file.operations.contains(Looper.getMainLooper().thread))
        } finally { model.cancel(); Dispatchers.resetMain() }
    }

    @Test fun seededConcurrentTakeRevokeAndExpiryTransferOwnershipExactlyOnce() {
        val workers = Executors.newFixedThreadPool(3)
        val jitter = Random(10152026)
        try {
            repeat(120) {
                val clock = AtomicLong(1)
                val store = DownloadTicketStore(clock::get)
                val file = receipt()
                val plan = plan(file)
                val token = checkNotNull(store.offer(plan))
                val owned = AtomicInteger()
                val start = CountDownLatch(1)
                val expire = jitter.nextBoolean()
                fun takeOnce() { if (store.take(token) === plan) owned.incrementAndGet() }
                val actions = listOf<() -> Unit>(
                    ::takeOnce,
                    { store.revoke(token) },
                    {
                        if (expire) clock.set(1 + TimeUnit.MILLISECONDS.toNanos(DownloadTicketStore.TTL_MILLIS))
                        takeOnce()
                    },
                )
                val runners = actions.shuffled(jitter).map { action ->
                    workers.submit { check(start.await(5, TimeUnit.SECONDS)); action() }
                }
                start.countDown()
                runners.forEach { it.get(5, TimeUnit.SECONDS) }
                assertNull(store.take(token))
                store.revoke(token)
                assertTrue(owned.get() in 0..1)
                if (owned.get() == 1) {
                    assertEquals(0, file.deletes.get())
                    assertTrue(file.isFile)
                    plan.discard()
                }
                assertDeletedOnce(file)
                assertFalse(file.operations.contains(Looper.getMainLooper().thread))
            }
        } finally { workers.shutdownNow() }
    }

    @Test fun aSecondOfferCannotReissueAnExpiredInlineFileWhileItsDeletionIsPending() {
        var now = 0L
        val store = DownloadTicketStore { now }
        val file = receipt()
        val offered = plan(file)
        val old = checkNotNull(store.offer(offered))
        now = TimeUnit.MILLISECONDS.toNanos(DownloadTicketStore.TTL_MILLIS)
        assertNull(store.offer(offered))
        assertNull(store.take(old))
        assertDeletedOnce(file)
    }

    @Test fun delayedExpiryCannotRevokeANewTicketOrAnAlreadyClaimedFile() {
        var now = 0L
        val store = DownloadTicketStore { now }
        val file = receipt()
        val plan = plan(file)
        val first = checkNotNull(store.offer(plan))
        assertSame(plan, store.take(first))
        assertTrue(file.operations.isEmpty())
        now = TimeUnit.MILLISECONDS.toNanos(DownloadTicketStore.TTL_MILLIS)
        val later = receipt()
        val replacement = plan(later)
        val second = checkNotNull(store.offer(replacement))
        store.revoke(first)
        assertTrue(file.isFile)
        assertSame(replacement, store.claim(second))
        assertTrue(later.isFile)
        plan.discard()
        replacement.discard()
        assertDeletedOnce(file)
        assertDeletedOnce(later)
    }

    @Test fun expiryFiresWithoutAnotherOfferAndAClaimUnschedulesItsTimer() {
        val timers = mutableListOf<FutureTask<Unit>>()
        val store = DownloadTicketStore(
            { task -> FutureTask(Runnable(task), Unit).also(timers::add) }, { 0L },
        )
        val first = receipt()
        val expired = checkNotNull(store.offer(plan(first)))
        timers.single().run()
        assertDeletedOnce(first)
        assertNull(store.claim(expired))
        val second = receipt()
        val token = checkNotNull(store.offer(plan(second)))
        val claimed = checkNotNull(store.claim(token))
        assertTrue(timers.last().isCancelled)
        timers.last().run()
        assertTrue(second.isFile)
        claimed.discard()
        assertDeletedOnce(second)
    }

    @Test fun cancellationDuringPostPreparationKeepsBodyIntactUntilWorkerExit() {
        cancelledPreparation(beforeSnapshot = true, fail = false, payload = "a".repeat(65_536))
    }

    @Test fun cancellationWinsOverLateNonSuspendingFailure() {
        cancelledPreparation(beforeSnapshot = true, fail = true, payload = "fixture")
    }

    @Test fun seededCancellationAcrossPostPreparationAndWorkerOutcomes() {
        val random = Random(20261209)
        repeat(24) {
            val beforeSnapshot = random.nextBoolean()
            val fail = random.nextBoolean()
            val payload = List(random.nextInt(1, 4096)) { random.nextInt(97, 123).toChar() }.joinToString("")
            cancelledPreparation(beforeSnapshot, fail, payload)
        }
    }

    @Test fun cancellationBeforeWorkerDispatchStillDiscardsTheForm() {
        val main = StandardTestDispatcher()
        Dispatchers.setMain(main)
        val form = postForm("fixture")
        val starts = AtomicInteger()
        val model = DocumentDownloadModel(postPlan(form), temp.root) { _, _, _ ->
            starts.incrementAndGet()
            error("Cancelled worker must not start")
        }
        try {
            model.start()
            model.cancel()
            main.scheduler.runCurrent()
            assertEquals(0, starts.get())
            assertEquals(0, form.size)
            assertEquals(DocumentDownloadState.EXPIRED, model.state)
            assertNull(model.problem)
        } finally {
            model.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun cancelledPreparation(beforeSnapshot: Boolean, fail: Boolean, payload: String) {
        val form = postForm(payload)
        val expected = form.body()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val snapshot = AtomicReference<ByteArray>()
        val file = if (fail) null else receipt()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
            Dispatchers.setMain(main)
            val model = DocumentDownloadModel(postPlan(form), temp.root) { request, _, progress ->
                val submission = checkNotNull(request.form)
                if (!beforeSnapshot) snapshot.set(submission.body())
                entered.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
                if (beforeSnapshot) snapshot.set(submission.body())
                progress(123)
                if (fail) throw DocumentDownloadException(DocumentDownloadProblem.SERVER)
                StagedDocument(checkNotNull(file), 4, "fixture")
            }
            try {
                runBlocking {
                    withContext(main) {
                        model.start()
                        model.viewModelScope.coroutineContext[Job]!!.children.single()
                            .invokeOnCompletion { completed.countDown() }
                    }
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    withContext(main) {
                        model.cancel()
                        model.cancel()
                        assertEquals(DocumentDownloadState.EXPIRED, model.state)
                        assertEquals(expected.size, form.size)
                    }
                    resume.countDown()
                    assertTrue(completed.await(5, TimeUnit.SECONDS))
                    assertTrue(expected.contentEquals(checkNotNull(snapshot.get())))
                    assertEquals(0, form.size)
                    withContext(main) {
                        assertEquals(DocumentDownloadState.EXPIRED, model.state)
                        assertNull(model.problem)
                        assertEquals(0L, model.received)
                        assertFalse(model.beginPicker())
                    }
                    file?.let(::assertDeletedOnce)
                }
            } finally {
                resume.countDown()
                runBlocking { withContext(main) { model.cancel() } }
                Dispatchers.resetMain()
                expected.fill(0)
                snapshot.get()?.fill(0)
            }
        }
    }

    private fun postForm(payload: String) = checkNotNull(
        FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("field", payload))),
    )

    private fun postPlan(form: FormSubmission) = checkNotNull(DocumentDownloadPlan.create(
        "https://sede.example/p", "https://sede.example/p", "recibo.pdf",
        "application/pdf", -1, null, form = form,
    ))

    private fun awaitExpiry(model: DocumentDownloadModel) = runBlocking {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val observer = Snapshot.registerGlobalWriteObserver { changes.trySend(Unit) }
        try {
            withTimeout(5_000) {
                Snapshot.sendApplyNotifications()
                while (model.state != DocumentDownloadState.EXPIRED) {
                    changes.receive()
                    Snapshot.sendApplyNotifications()
                }
            }
        } finally {
            observer.dispose()
            changes.close()
        }
    }

    private fun receipt() = ObservedFile(temp.newFile()).apply { writeText("%PDF") }

    private fun plan(file: File) = checkNotNull(DocumentDownloadPlan.inline(
        "https://sede.example/p", StagedDocument(file, 4, "fixture"), "recibo.pdf", "application/pdf", null,
    ))

    private fun assertDeletedOnce(file: ObservedFile) {
        assertTrue(file.deleted.await(5, TimeUnit.SECONDS))
        assertFalse(file.isFile)
        assertEquals(1, file.deletes.get())
    }

    private class ObservedFile(path: File) : File(path.path) {
        val operations = ConcurrentLinkedQueue<Thread>()
        val deletes = AtomicInteger()
        val inspected = CountDownLatch(1)
        val deleted = CountDownLatch(1)
        override fun length(): Long {
            operations.add(Thread.currentThread())
            return super.length().also { inspected.countDown() }
        }
        override fun delete(): Boolean {
            operations.add(Thread.currentThread())
            deletes.incrementAndGet()
            return super.delete().also { deleted.countDown() }
        }
    }
}
