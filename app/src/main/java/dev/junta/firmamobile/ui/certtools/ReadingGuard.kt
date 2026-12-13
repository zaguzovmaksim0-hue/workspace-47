package dev.junta.firmamobile.ui.certtools

import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.certificate.radar.HealthReader
import dev.junta.firmamobile.certificate.radar.HealthReading
import dev.junta.firmamobile.lockpolicy.VaultEvent
import dev.junta.firmamobile.lockpolicy.VaultLockPolicy
import dev.junta.firmamobile.lockpolicy.VaultSample
import dev.junta.firmamobile.lockpolicy.VaultTimeouts
import dev.junta.firmamobile.lockpolicy.VaultWindow
import dev.junta.firmamobile.lockpolicy.VerificationOutcome
import dev.junta.firmamobile.lockpolicy.VerificationTicket
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val IDLE_MILLIS = 60_000L
private const val REVIEW_MILLIS = 15_000L

/** Gates only the detail preview; cannot unlock, prolong, or authorize the real certificate session. */
internal class ReadingGuard(
    private val reader: HealthReader,
    private val sample: () -> VaultSample,
) {
    private var policy by mutableStateOf(VaultLockPolicy(VaultTimeouts(IDLE_MILLIS, 0, REVIEW_MILLIS)))
    private var result by mutableStateOf<HealthReading?>(null)
    val reading: HealthReading? get() = result.takeIf { policy.canRevealContent }
    val nextCheck: Long? get() = policy.nextCheckInMillis
    var failed by mutableStateOf(false)
        private set

    private var entered = false
    private var request: VerificationTicket? = null

    /** A clock tick or returning to a dialog cannot silently renew a preview after its grant was lost. */
    suspend fun onFocus(focused: Boolean, now: Instant) {
        when {
            !focused -> conceal()
            entered -> refresh()
            else -> read(now, null)
        }
    }

    fun conceal() {
        request = null
        policy = policy.advance(null, VaultEvent.LockNow)
        result = null
    }

    fun refresh() {
        policy = policy.advance(sample())
        if (!policy.canRevealContent || !reader.isCurrent()) result = null
    }

    suspend fun read(now: Instant, holder: String?) {
        entered = true
        request = null
        policy = policy.advance(sample(), VaultEvent.LockNow).advance(sample(), VaultEvent.RequestVerification)
        result = null
        val ticket = policy.launch ?: return
        request = ticket
        val report = withContext(Dispatchers.Default) { runCatching { reader.inspect(now, holder) }.getOrNull() }
        if (request !== ticket) return
        request = null
        val verified = report != null && reader.isCurrent()
        val outcome = if (verified) VerificationOutcome.VERIFIED else VerificationOutcome.REJECTED
        policy = policy.advance(sample(), VaultEvent.Result(ticket, outcome))
        result = report.takeIf { policy.canRevealContent && verified }
        failed = result == null
    }
}

private fun View.readingSample(lifecycle: Lifecycle): VaultSample {
    val dialog = generateSequence(parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()
    val flags = dialog?.window?.attributes?.flags ?: 0
    val protected = (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    val active = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && hasWindowFocus() && isShown
    val availability = if (protected && active) VaultWindow.SECURE_FOREGROUND else VaultWindow.UNAVAILABLE
    return VaultSample(SystemClock.elapsedRealtime(), availability)
}

@Composable
internal fun guardedReading(reader: HealthReader, now: Instant): ReadingGuard {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focused = LocalWindowInfo.current.isWindowFocused
    val guard = remember(reader, view, lifecycle) { ReadingGuard(reader) { view.readingSample(lifecycle) } }
    DisposableEffect(guard) {
        val subscription = reader.watch(guard::conceal)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) guard.conceal() }
        lifecycle.addObserver(observer)
        onDispose {
            subscription.close()
            lifecycle.removeObserver(observer)
            guard.conceal()
        }
    }
    LaunchedEffect(guard, focused, now) {
        guard.onFocus(focused, now)
    }
    val deadline = guard.nextCheck
    LaunchedEffect(guard, deadline) {
        if (deadline != null) {
            delay(deadline)
            guard.refresh()
        }
    }
    return guard
}
