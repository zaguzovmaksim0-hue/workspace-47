package dev.junta.firmamobile.browser

import android.content.Context
import android.os.Message
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.ui.popupBlockNextStep
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class BrowserPopupBlockReasonTest {
    @Test
    fun seededDepthBusyAndOwnerAreExplainedWithoutMutatingTheStack() {
        val random = Random(0x13031)
        repeat(512) {
            val stack = BrowserPopupStack()
            val attempts = random.nextInt(6)
            repeat(attempts) { i ->
                val accepted = stack.push(stack.tokens.lastOrNull(), UUID(0, i.toLong())) {}
                assertEquals(i < MAX_POPUP_DEPTH, accepted)
            }
            val snapshot = stack.tokens
            val owner = if (random.nextBoolean()) snapshot.lastOrNull() else UUID(1, 0)
            val foreground = random.nextBoolean()
            val busy = random.nextBoolean()
            val expected = when {
                owner != snapshot.lastOrNull() || !foreground -> PopupBlockReason.OWNER_NOT_ACTIVE
                snapshot.size >= MAX_POPUP_DEPTH -> PopupBlockReason.DEPTH_LIMIT_REACHED
                busy -> PopupBlockReason.OPERATION_IN_PROGRESS
                else -> null
            }
            assertEquals(expected, stack.blockReason(owner, foreground, busy))
            assertEquals(stack.blockReason(owner) == null, stack.canPush(owner))
            assertEquals(snapshot, stack.tokens)
        }
    }

    @Test
    fun retiringParentCannotOpenAnotherWindowUntilCleanupFinishes() {
        val stack = BrowserPopupStack()
        val token = UUID(1, 1)
        assertTrue(stack.push(null, token) {
            assertEquals(PopupBlockReason.OPERATION_IN_PROGRESS, stack.blockReason(null))
            assertFalse(stack.canPush(null))
        })
        assertTrue(stack.remove(token))
        assertNull(stack.blockReason(null))
    }

    @Test
    fun reservationReportsOccupiedSlotStaleOwnerAndClockFailureWithoutIssuingAnotherTicket() {
        val owner = Any()
        val lease = PopupOwnerLease<Any>({ who, epoch -> who === owner && epoch == 4L }, { 0L })
        val first = lease.reserveWithReason(owner, 4, requiresConfirmation = true) as PopupReservation.Granted
        assertFalse(lease.canAttach(first.token))
        assertEquals(PopupReservation.Blocked(PopupBlockReason.LEASE_UNAVAILABLE), lease.reserveWithReason(owner, 4))
        assertTrue(lease.confirm(first.token))
        assertTrue(lease.release(first.token))
        assertEquals(PopupReservation.Blocked(PopupBlockReason.OWNER_NOT_ACTIVE), lease.reserveWithReason(Any(), 4))
        assertEquals(PopupReservation.Blocked(PopupBlockReason.OWNER_NOT_ACTIVE), lease.reserveWithReason(owner, 3))
        val brokenClock = PopupOwnerLease<Any>({ _, _ -> true }, { error("synthetic clock") })
        assertEquals(PopupReservation.Blocked(PopupBlockReason.LEASE_UNAVAILABLE), brokenClock.reserveWithReason(owner, 4))
        assertFalse(brokenClock.hasWindow)
    }

    @Test
    fun allKnownReasonsAndUnspecifiedRefusalHaveDifferentNextSteps() {
        val reasons = PopupBlockReason.values().toList() + listOf(null)
        assertEquals(reasons.size, reasons.map(::popupBlockNextStep).toSet().size)
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserPopupBlockDispatchTest {
    private class Owner(context: Context) : WebView(context) {
        var visibleOwner = true
        var page: String? = "https://sede.example.es/entrada"
        override fun isShown(): Boolean = visibleOwner
        override fun hasWindowFocus(): Boolean = visibleOwner
        override fun getUrl(): String? = page
    }

    @Test
    fun legacyRejectionNeverInventsAnOperationOrLeaseAndNeverRepeatsCreation() {
        val owner = Owner(ApplicationProvider.getApplicationContext())
        val message = Message.obtain()
        try {
            val reasons = mutableListOf<PopupBlockReason?>()
            val client = JuntaWebChromeClient()
            client.onPopupBlocked = { _, reason -> reasons.add(reason) }
            var calls = 0
            client.createWindow = { _, _, _, _ -> calls++; false }
            assertFalse(client.onCreateWindow(owner, false, true, message))
            owner.page = null
            assertFalse(client.onCreateWindow(owner, false, true, message))
            owner.visibleOwner = false
            assertFalse(client.onCreateWindow(owner, false, true, message))
            owner.visibleOwner = true
            assertFalse(client.onCreateWindow(owner, false, false, message))
            assertEquals(4, calls)
            assertEquals(listOf(null, PopupBlockReason.MISSING_VALID_OWNER_URL), reasons)
            client.createWindow = null
            assertFalse(client.onCreateWindow(owner, false, true, message))
            assertEquals(2, reasons.size)
        } finally {
            message.recycle()
            owner.destroy()
        }
    }

    @Test
    fun detailedHostReportsExactlyItsDecisionAndSuccessfulHandoffsStaySilent() {
        val owner = Owner(ApplicationProvider.getApplicationContext())
        val message = Message.obtain()
        try {
            val client = JuntaWebChromeClient()
            val reasons = mutableListOf<PopupBlockReason?>()
            var calls = 0
            client.onPopupBlocked = { _, reason -> reasons.add(reason) }
            for (reason in PopupBlockReason.values()) {
                client.createWindow = PopupWindowRequest { view, _, _, actual ->
                    assertSame(owner, view)
                    assertSame(message, actual)
                    calls++
                    PopupWindowDecision.Blocked(reason)
                }
                assertFalse(client.onCreateWindow(owner, false, true, message))
            }
            client.createWindow = PopupWindowRequest { _, _, _, _ -> calls++; PopupWindowDecision.Handled }
            assertTrue(client.onCreateWindow(owner, false, true, message))
            assertEquals(PopupBlockReason.values().size + 1, calls)
            assertEquals(PopupBlockReason.values().toList(), reasons)
        } finally {
            message.recycle()
            owner.destroy()
        }
    }
}
