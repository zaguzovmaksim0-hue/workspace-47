package dev.junta.firmamobile.ui

import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

/** Protect the actual dialog window, not merely its content view (or the Activity behind it). */
@Composable
internal fun FilterObscuredTouches() {
    val view = LocalView.current
    DisposableEffect(view) {
        val restoreView = acquireViewFilter(view)
        val restoreDispatch = view.consentWindow()?.let(::protectTouchDispatch)
        onDispose { restoreDispatch?.invoke(); restoreView() }
    }
}

private fun View.consentWindow(): Window? {
    val dialog = generateSequence(parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()
    return dialog?.window ?: generateSequence(context) { current ->
        (current as? ContextWrapper)?.baseContext?.takeIf { it !== current }
    }.filterIsInstance<Activity>().firstOrNull()?.window
}

private class ViewFilter(val previous: Boolean, var owners: Int = 0)
private val viewFilters = WeakHashMap<View, ViewFilter>()

// All installs/disposals run on the window's UI thread. A sibling guard must survive disposal.
private fun acquireViewFilter(view: View): () -> Unit {
    val filter = viewFilters.getOrPut(view) { ViewFilter(view.filterTouchesWhenObscured) }
    filter.owners++
    view.filterTouchesWhenObscured = true
    return {
        if (--filter.owners == 0) {
            viewFilters.remove(view)
            view.filterTouchesWhenObscured = filter.previous
        }
    }
}

internal fun protectTouchDispatch(window: Window): () -> Unit {
    hideConsentOverlaysIfSupported(window)
    val previous = window.callback ?: return {}
    val guard = previous as? ConsentWindowGuard ?: ConsentWindowGuard(previous).also { window.callback = it }
    guard.owners++
    var released = false
    return {
        if (!released) {
            released = true
            guard.owners--
            if (guard.owners == 0 && window.callback === guard) window.callback = guard.delegate
        }
    }
}

private fun hideConsentOverlaysIfSupported(window: Window) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        try {
            // Monotonic for this window; never clear another owner's protection or change FLAG_SECURE.
            window.setHideOverlayWindows(true)
        } catch (_: SecurityException) {
            // If overlay hiding is unavailable, the independent touch dispatcher still rejects obscured input.
        }
    }
}

private class ConsentWindowGuard(val delegate: Window.Callback) : Window.Callback by delegate {
    var owners = 0
    private val sequence = ConsentTouchSequence()

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (owners == 0) return delegate.dispatchTouchEvent(event)
        return when (sequence.route(event.actionMasked, event.flags)) {
            ConsentTouchRoute.FORWARD -> delegate.dispatchTouchEvent(event)
            ConsentTouchRoute.BLOCK -> true
            ConsentTouchRoute.CANCEL -> {
                // A clean CANCEL clears a pressed target even when View's framework filter drops obscured flags.
                val cancel = MotionEvent.obtain(event.downTime, event.eventTime, MotionEvent.ACTION_CANCEL,
                    event.x, event.y, 0)
                try { delegate.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                true
            }
        }
    }
}

internal enum class ConsentTouchRoute { FORWARD, CANCEL, BLOCK }

/** Only a wholly clean DOWN … UP may reach a consent control; an interrupted press cannot resume. */
internal class ConsentTouchSequence {
    private var tracking = false

    fun route(action: Int, flags: Int): ConsentTouchRoute {
        val obscured = flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
            MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
        if (obscured) {
            val result = if (tracking) ConsentTouchRoute.CANCEL else ConsentTouchRoute.BLOCK
            tracking = false
            return result
        }
        if (action == MotionEvent.ACTION_DOWN) tracking = true
        // Android may report a clean standalone OUTSIDE to dismiss a dialog; it is not a click.
        val result = if (tracking || action == MotionEvent.ACTION_OUTSIDE) ConsentTouchRoute.FORWARD
        else ConsentTouchRoute.BLOCK
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) tracking = false
        return result
    }
}
