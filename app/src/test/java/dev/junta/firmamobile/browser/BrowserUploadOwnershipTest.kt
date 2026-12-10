package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@LooperMode(LooperMode.Mode.PAUSED)
class BrowserUploadOwnershipTest {
    private val first = Uri.parse("content://documents.example/item/1")
    private val second = Uri.parse("content://documents.example/item/2")

    @Test fun typedFailuresAreDeliveredOnlyForTheCurrentPickerAndCancellationIsSilent() {
        withView { view ->
            val outcomes = mutableListOf<UploadChooserOutcome>()
            val replies = mutableListOf<List<Uri>?>()
            var readable = false
            var pickerAvailable = true
            val worker = UploadPermissionGate()
            val chooser = BrowserFileChooser({ 2L }, { it === view }, { readable }, {
                if (!pickerAvailable) throw android.content.ActivityNotFoundException()
            }, worker)
            chooser.onOutcome = { owner, outcome ->
                assertEquals(view, owner)
                outcomes += outcome
            }
            fun open(multiple: Boolean = false, mode: Int? = null) {
                chooser.open(view, { replies.add(it?.toList()) }, params(multiple, mode))
            }
            open()
            chooser.deliver(Activity.RESULT_CANCELED, null)
            assertEquals(emptyList<UploadChooserOutcome>(), outcomes)
            open()
            open()
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            worker.drain()
            assertEquals(
                listOf(UploadChooserOutcome.Busy, UploadChooserOutcome.UnreadableProviderFile),
                outcomes,
            )
            readable = true
            open()
            chooser.deliver(Activity.RESULT_OK, Intent().apply {
                clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
            })
            open(mode = FileChooserParams.MODE_SAVE)
            pickerAvailable = false
            open()
            assertEquals(
                listOf(
                    UploadChooserOutcome.Busy, UploadChooserOutcome.UnreadableProviderFile,
                    UploadChooserOutcome.TooManyFiles(1), UploadChooserOutcome.UnsupportedMode,
                    UploadChooserOutcome.PickerUnavailable,
                ),
                outcomes,
            )
            assertEquals(List<List<Uri>?>(6) { null }, replies)
        }
    }

    @Test fun cancellationDuringProviderCheckRepliesOnceAndNeverReturnsTheDocument() {
        withView { view ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val replies = mutableListOf<List<Uri>?>()
            val outcomes = mutableListOf<UploadChooserOutcome>()
            val worker = UploadPermissionGate()
            val chooser = BrowserFileChooser({ 2L }, { it === view }, {
                entered.countDown()
                check(release.await(15, TimeUnit.SECONDS)) { "permission gate timed out" }
                true
            }, {}, worker)
            chooser.onOutcome = { _, outcome -> outcomes += outcome }
            val reply = openWeakReply(chooser, view, replies)
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            val running = worker.start()
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                assertTrue(chooser.pickerBusy)
                chooser.cancel()
                assertTrue(!chooser.pickerBusy)
                assertEquals(listOf<List<Uri>?>(null), replies)
                repeat(100) {
                    if (reply.get() != null) {
                        System.gc()
                        Thread.sleep(10)
                    }
                }
                assertNull("cancelled callback retained by blocked worker", reply.get())
                assertTrue("provider must still be blocked", !running.isDone)
            } finally {
                release.countDown()
                running.get(5, TimeUnit.SECONDS)
                worker.drain()
                chooser.cancel()
            }
            assertEquals(listOf<List<Uri>?>(null), replies)
            assertTrue(outcomes.isEmpty())
        }
    }

    @Test fun seededSelectionsBelongOnlyToTheirStillCurrentDocument() {
        val random = Random(940611)
        withView { view ->
            repeat(72) { index ->
                val multiple = random.nextBoolean()
                val changesDocument = index % 3 == 0
                val canceled = index % 11 == 0
                val two = random.nextBoolean()
                var epoch = random.nextLong(1, 10000)
                var opened: Intent? = null
                val replies = mutableListOf<List<Uri>?>()
                val worker = UploadPermissionGate()
                val chooser = BrowserFileChooser({ epoch }, { it === view }, {
                    assertNotSame(Looper.getMainLooper().thread, Thread.currentThread())
                    true
                }, { opened = it }, worker)
                chooser.open(view, { replies.add(it?.toList()) }, params(multiple))
                val picker = checkNotNull(opened)
                assertEquals(multiple, picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
                // Unknown signature extensions must remain selectable from generic SAF providers.
                assertEquals("*/*", picker.type)
                assertNull(picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
                val result = Intent().setData(first)
                if (two) result.clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
                chooser.deliver(if (canceled) Activity.RESULT_CANCELED else Activity.RESULT_OK, result)
                chooser.deliver(Activity.RESULT_OK, result)
                if (changesDocument) epoch++
                worker.drain()
                val expected = when {
                    canceled || changesDocument || (two && !multiple) -> null
                    two -> listOf(first, second)
                    else -> listOf(first)
                }
                assertEquals("case $index", listOf(expected), replies)
            }
        }
    }

    @Test fun validationReplacementNavigationCloseAndProviderFailureSettleOnce() {
        withView { view -> repeat(9) { checkValidationTransition(view, it) } }
    }

    @Test fun seededValidationTransitionsIsolateNewPickerOwnership() {
        val random = Random(904)
        withView { view -> repeat(60) { checkValidationTransition(view, random.nextInt(9)) } }
    }

    @Test fun seededPickerStateMachineMatchesReferenceAcrossInterleavedActions() {
        val random = Random(3301)
        withView { view ->
            var epoch = 1L
            var current = true
            val worker = UploadPermissionGate()
            val chooser = BrowserFileChooser({ epoch }, { current && it === view }, { uri ->
                assertNotSame(Looper.getMainLooper().thread, Thread.currentThread())
                uri == first
            }, {}, worker)
            val actual = mutableListOf<Pair<Int, List<Uri>?>>()
            val expected = mutableListOf<Pair<Int, List<Uri>?>>()
            var pending: Int? = null
            var pickerOutstanding = false
            var validating = false
            var allowed = false
            var id = 0
            fun settle(value: List<Uri>?) {
                pending?.let { expected.add(it to value) }
                pending = null
                validating = false
            }

            repeat(300) { step ->
                when (random.nextInt(7)) {
                    0 -> {
                        val request = ++id
                        if (pickerOutstanding || !current) {
                            expected.add(request to null)
                        } else {
                            settle(null)
                            pending = request
                            pickerOutstanding = true
                        }
                        chooser.open(view, {
                            assertSame(Looper.getMainLooper().thread, Thread.currentThread())
                            actual.add(request to it?.toList())
                        }, params(false))
                    }
                    1 -> {
                        val ok = random.nextBoolean()
                        val uri = if (random.nextBoolean()) first else second
                        if (pickerOutstanding) {
                            pickerOutstanding = false
                            if (pending != null && ok && current) {
                                validating = true
                                allowed = uri == first
                            } else settle(null)
                        }
                        chooser.deliver(
                            if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED,
                            Intent().setData(uri),
                        )
                    }
                    2 -> {
                        settle(null)
                        chooser.cancel()
                    }
                    3 -> {
                        if (validating) settle(if (allowed) listOf(first) else null)
                        worker.drain()
                    }
                    4 -> {
                        settle(null)
                        epoch++
                        chooser.cancel()
                    }
                    5 -> {
                        settle(null)
                        current = false
                        chooser.cancel()
                    }
                    6 -> current = true
                    else -> Unit
                }
                assertEquals("step $step callbacks", expected, actual)
                assertEquals("step $step busy", pickerOutstanding || pending != null, chooser.pickerBusy)
            }
            settle(null)
            chooser.cancel()
            chooser.deliver(Activity.RESULT_CANCELED, null)
            worker.drain()
            assertEquals(expected, actual)
            assertEquals(id, actual.size)
            assertEquals(id, actual.map { it.first }.distinct().size)
        }
    }

    @Test fun closeCancelsPendingRequestAndRejectsSubsequentOpen() {
        withView { view ->
            val worker = UploadPermissionGate()
            var launches = 0
            var readChecks = 0
            val replies = mutableListOf<List<Uri>?>()
            val chooser = BrowserFileChooser({ 2L }, { it === view }, {
                readChecks++
                true
            }, { launches++ }, worker)
            chooser.open(view, { replies.add(it?.toList()) }, params(false))
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            chooser.close()
            worker.drain()
            chooser.open(view, { replies.add(it?.toList()) }, params(false))
            assertEquals(1, launches)
            assertFalse(chooser.pickerBusy)
            assertEquals(listOf<List<Uri>?>(null, null), replies)
            assertEquals(0, readChecks)
        }
    }

    @Test fun reentrantCloseDuringSupersessionRejectsNewRequest() {
        withView { view ->
            val worker = UploadPermissionGate()
            var launches = 0
            var readChecks = 0
            val firstReplies = mutableListOf<List<Uri>?>()
            val secondReplies = mutableListOf<List<Uri>?>()
            lateinit var chooser: BrowserFileChooser
            chooser = BrowserFileChooser({ 2L }, { it === view }, {
                readChecks++
                true
            }, { launches++ }, worker)
            chooser.open(view, {
                firstReplies.add(it?.toList())
                chooser.close()
            }, params(false))
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            chooser.open(view, { secondReplies.add(it?.toList()) }, params(false))
            worker.drain()
            assertEquals(1, launches)
            assertFalse(chooser.pickerBusy)
            assertEquals(listOf<List<Uri>?>(null), firstReplies)
            assertEquals(listOf<List<Uri>?>(null), secondReplies)
            assertEquals(0, readChecks)
        }
    }

    private fun checkValidationTransition(view: WebView, mode: Int) {
        var current = true
        var epoch = 2L
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val old = mutableListOf<List<Uri>?>()
        val next = mutableListOf<List<Uri>?>()
        val outcomes = mutableListOf<UploadChooserOutcome>()
        val worker = UploadPermissionGate()
        val chooser = BrowserFileChooser({ epoch }, { current && it === view }, { uri ->
            assertNotSame(Looper.getMainLooper().thread, Thread.currentThread())
            if (uri == first) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "permission gate timed out" }
                if (mode == 5) throw IllegalStateException("synthetic provider failure")
            }
            uri != first || mode != 4
        }, {}, worker)
        chooser.onOutcome = { _, outcome ->
            assertSame(Looper.getMainLooper().thread, Thread.currentThread())
            outcomes += outcome
        }
        fun open(replies: MutableList<List<Uri>?>) {
            chooser.open(view, {
                assertSame(Looper.getMainLooper().thread, Thread.currentThread())
                replies.add(it?.toList())
            }, params(false))
        }
        open(old)
        chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
        val running = worker.start()
        try {
            assertTrue("worker never entered permission check", entered.await(5, TimeUnit.SECONDS))
            assertEquals(emptyList<List<Uri>?>(), old)
            assertTrue(chooser.pickerBusy)
            when (mode) {
                0 -> open(next) // supersede without an explicit cancel
                1 -> { epoch++; chooser.cancel() } // navigation callback
                2 -> { current = false; chooser.cancel() } // closed/replaced WebView
                3 -> chooser.cancel()
                6 -> epoch++ // stale epoch even without explicit cancellation
                7 -> current = false // stale owner even without explicit cancellation
                else -> Unit
            }
            if (mode in 0..3) {
                assertEquals(listOf<List<Uri>?>(null), old)
                assertEquals(emptyList<UploadChooserOutcome>(), outcomes)
                current = true
                if (mode != 0) open(next)
                chooser.deliver(Activity.RESULT_OK, Intent().setData(second))
                worker.drain()
                assertEquals(listOf(listOf(second)), next)
            } else {
                assertEquals(emptyList<List<Uri>?>(), old)
            }
        } finally {
            release.countDown()
            running.get(5, TimeUnit.SECONDS)
            worker.drain()
            chooser.cancel()
        }
        val expected = if (mode == 8) listOf(first) else null
        assertEquals("mode $mode", listOf(expected), old)
        val expectedOutcomes = if (mode == 4 || mode == 5) {
            listOf(UploadChooserOutcome.UnreadableProviderFile)
        } else emptyList()
        assertEquals(expectedOutcomes, outcomes)
        if (mode !in 0..3) {
            current = true
            open(next)
            chooser.deliver(Activity.RESULT_OK, Intent().setData(second))
            worker.drain()
        }
        chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
        chooser.cancel()
        assertEquals(listOf(expected), old)
        assertEquals(listOf(listOf(second)), next)
    }

    // Keep the callback's strong reference out of the test's waiting stack frame.
    private fun openWeakReply(
        chooser: BrowserFileChooser,
        view: WebView,
        replies: MutableList<List<Uri>?>,
    ): WeakReference<ValueCallback<Array<Uri>>> {
        val callback = ValueCallback<Array<Uri>> { replies.add(it?.toList()) }
        chooser.open(view, callback, params(false))
        return WeakReference(callback)
    }

    private fun params(multiple: Boolean, mode: Int? = null) = object : FileChooserParams() {
        override fun getMode(): Int = mode ?: if (multiple) MODE_OPEN_MULTIPLE else MODE_OPEN
        override fun getAcceptTypes() = arrayOf(".pdf,.jpg,.xml,.xsig")
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT)
    }

    private fun withView(block: (WebView) -> Unit) {
        val view = WebView(RuntimeEnvironment.getApplication())
        try { block(view) } finally { view.destroy() }
    }
}

/** A deterministic dispatch queue whose tasks actually execute on a non-main thread. */
internal class UploadPermissionGate : CoroutineDispatcher() {
    private val queue = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.add(block)
    }

    fun start(): FutureTask<Unit> {
        val task = FutureTask<Unit> { checkNotNull(queue.poll()) { "missing worker dispatch" }.run() }
        Thread(task, "upload-permission-test").apply { isDaemon = true }.start()
        return task
    }

    fun drain() {
        shadowOf(Looper.getMainLooper()).idle()
        while (queue.isNotEmpty()) {
            start().get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
