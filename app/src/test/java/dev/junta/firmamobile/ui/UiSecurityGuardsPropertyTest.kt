package dev.junta.firmamobile.ui

import android.app.Activity
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.Window
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import dev.junta.firmamobile.signing.PdfPreviewLimits
import dev.junta.firmamobile.testing.createComposeRule
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Only synthetic window events, scalar PDF dimensions and disposable in-memory owners. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class UiSecurityGuardsPropertyTest {
    @get:Rule val rule = createComposeRule()

    @Test fun composeConsentInstallsOnTheDialogNotTheActivityBehindIt() {
        val visible = mutableStateOf(false)
        lateinit var host: Window
        lateinit var dialog: Window
        lateinit var original: Window.Callback
        lateinit var hostCallback: Window.Callback
        rule.setContent {
            val context = LocalView.current.context
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>().first()
            Dialog(onDismissRequest = {}) {
                val window = (LocalView.current.parent as DialogWindowProvider).window
                SideEffect { host = activity.window; dialog = window }
                if (visible.value) FilterObscuredTouches()
                Text("test")
            }
        }
        rule.runOnIdle {
            assertNotSame(host, dialog)
            original = checkNotNull(dialog.callback)
            hostCallback = checkNotNull(host.callback)
            visible.value = true
        }
        rule.runOnIdle {
            assertNotSame(original, dialog.callback)
            assertSame(hostCallback, host.callback)
            visible.value = false
        }
        rule.runOnIdle { assertSame(original, dialog.callback) }
    }

    @Config(sdk = [30, 35])
    @Test fun overlappingWindowOwnersCancelAnInterruptedGestureAndRestoreOnlyOnce() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val window = controller.get().window
            val original = checkNotNull(window.callback)
            val delivered = mutableListOf<Int>()
            val recorder = object : Window.Callback by original {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    delivered += event.actionMasked
                    return true
                }
            }
            window.callback = recorder
            val releaseFirst = protectTouchDispatch(window)
            val releaseSecond = protectTouchDispatch(window)
            releaseFirst()
            releaseFirst()
            dispatch(window, MotionEvent.ACTION_DOWN, 0)
            dispatch(window, MotionEvent.ACTION_MOVE, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
            dispatch(window, MotionEvent.ACTION_UP, 0)
            dispatch(window, MotionEvent.ACTION_DOWN, MotionEvent.FLAG_WINDOW_IS_OBSCURED)
            dispatch(window, MotionEvent.ACTION_UP, 0)
            dispatch(window, MotionEvent.ACTION_DOWN, 0)
            dispatch(window, MotionEvent.ACTION_UP, 0)
            assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), delivered)
            releaseSecond()
            assertSame(recorder, window.callback)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun onlyWhollyUnobscuredGesturesCanComplete() {
        val random = Random(61201L)
        val guard = ConsentTouchSequence()
        repeat(512) {
            val flags = List(random.nextInt(8) + 2) { random.nextInt(5).let { if (it <= 2) it else 0 } }
            var cancelCount = 0
            flags.forEachIndexed { index, flag ->
                val action = when (index) {
                    0 -> MotionEvent.ACTION_DOWN
                    flags.lastIndex -> MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
                val result = guard.route(action, flag)
                if (result == ConsentTouchRoute.CANCEL) cancelCount++
                assertEquals(flags.take(index + 1).all { it == 0 }, result == ConsentTouchRoute.FORWARD)
            }
            assertEquals(if (flags.first() == 0 && flags.any { it != 0 }) 1 else 0, cancelCount)
        }
    }

    @Test fun armingUsesAFullIntervalAndNeverAcceptsABackwardClock() {
        val delayNanos = CONSENT_ARM_DELAY_MS * 1_000_000L
        val random = Random(403L)
        repeat(256) {
            val start = random.nextInt().toLong()
            assertFalse(consentIntervalElapsed(start, start + delayNanos - 1))
            assertTrue(consentIntervalElapsed(start, start + delayNanos))
            assertFalse(consentIntervalElapsed(start, start - 1))
        }
        assertFalse(consentIntervalElapsed(Long.MAX_VALUE, Long.MIN_VALUE))
    }

    @Test fun boundedPreviewRejectsInvalidMetadataBeforeOpeningAPageOrAllocatingPixels() {
        assertFalse(PdfPreviewBudget.acceptsBytes(0))
        assertTrue(PdfPreviewBudget.acceptsBytes(PdfPreviewBudget.MAX_INPUT_BYTES))
        assertFalse(PdfPreviewBudget.acceptsBytes(PdfPreviewBudget.MAX_INPUT_BYTES + 1))
        assertFalse(PdfPreviewBudget.acceptsPages(0))
        assertTrue(PdfPreviewBudget.acceptsPages(PdfPreviewBudget.MAX_PAGES))
        assertFalse(PdfPreviewBudget.acceptsPages(PdfPreviewBudget.MAX_PAGES + 1))
        for (invalid in listOf(0, -1, PdfPreviewBudget.MAX_PAGE_POINTS + 1, Int.MAX_VALUE)) {
            assertTrue(runCatching { PdfPreviewBudget.dimensions(invalid, 10) }.isFailure)
            assertTrue(runCatching { PdfPreviewBudget.dimensions(10, invalid) }.isFailure)
        }
        assertEquals(1 to 1, PdfPreviewBudget.dimensions(1, 1))
        val random = Random(470045L)
        repeat(512) {
            val w = random.nextInt(PdfPreviewBudget.MAX_PAGE_POINTS) + 1
            val h = random.nextInt(PdfPreviewBudget.MAX_PAGE_POINTS) + 1
            val actual = PdfPreviewBudget.dimensions(w, h)
            val priorLimits = PdfPreviewLimits.dimensions(w, h)
            assertTrue(actual.first in 1..minOf(w, priorLimits.first))
            assertTrue(actual.second in 1..minOf(h, priorLimits.second))
            assertTrue(actual.first.toLong() * actual.second <= 1_500_000L)
        }
    }

    @Test fun supersededOwnersCannotReleaseOrConsumeNewWork() {
        val resources = BrowserOwnedResourceLease<Any, CountedResource>()
        val clear = BrowserDataClearCompletionLease<Any>()
        val random = Random(3226L)
        val owners = List(3) { Any() }
        var pending: BrowserDataClearCompletionLease.Request<Any>? = null
        var live: CountedResource? = null
        var currentOwner: Any? = null
        val created = mutableListOf<CountedResource>()
        val requests = mutableListOf<BrowserDataClearCompletionLease.Request<Any>>()
        repeat(512) {
            val owner = owners[random.nextInt(owners.size)]
            when (random.nextInt(6)) {
                0 -> {
                    live = CountedResource().also { resources.bind(owner, it); created += it }
                    currentOwner = owner
                }
                1 -> {
                    assertEquals(currentOwner === owner, resources.release(owner))
                    if (currentOwner === owner) { currentOwner = null; live = null }
                }
                2 -> { resources.close(); currentOwner = null; live = null }
                3 -> { pending = clear.begin(owner).also { requests += it } }
                4 -> {
                    if (requests.isNotEmpty()) {
                        val candidate = requests[random.nextInt(requests.size)]
                        assertEquals(candidate === pending, clear.consume(candidate))
                        if (candidate === pending) pending = null
                    }
                }
                else -> { clear.invalidate(); pending = null }
            }
            assertSame(live, resources.current())
            assertTrue(created.all { it.closes == if (it === live) 0 else 1 })
        }
        resources.close()
        assertTrue(created.all { it.closes == 1 })
    }

    @Test fun addingACompetingOwnerNeverOpensAnAdmissionAndCapturedStateIsImmutable() {
        val random = Random(1977L)
        repeat(128) {
            val owners = BrowserOperation.entries.filter { random.nextBoolean() }.toMutableSet()
            val captured = BrowserOperationState(owners)
            val snapshot = owners.toSet()
            owners.clear()
            for (admission in BrowserAdmission.entries) {
                val expected = snapshot.any { BrowserOperationState(setOf(it)).blocks(admission) }
                assertEquals(expected, captured.blocks(admission))
            }
            assertEquals(snapshot.isNotEmpty(), captured.blocks(BrowserAdmission.EXTERNAL_APP))
        }
    }

    private class CountedResource : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }

    private fun dispatch(window: Window, action: Int, flags: Int) {
        val event = MotionEvent.obtain(0L, 10L, action, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
            arrayOf(MotionEvent.PointerCoords().apply { x = 1f; y = 1f }),
            0, 0, 1f, 1f, 0, 0, 0, flags)
        try { checkNotNull(window.callback).dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
