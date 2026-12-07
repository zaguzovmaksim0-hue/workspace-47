package dev.junta.firmamobile.ui

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/** Register the actual secure dialog's view, not a boolean saying a dialog is expected. */
@Composable
internal fun ExternalOwnerWindow(
    generation: Long?,
    onWindow: ((Long, View, Boolean?) -> Unit)?,
) {
    val view = LocalView.current
    DisposableEffect(view, generation, onWindow != null) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener {
            if (generation != null) onWindow?.invoke(generation, view, null)
        }
        if (generation != null && onWindow != null) {
            view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
            onWindow(generation, view, true)
        }
        onDispose {
            if (generation != null && onWindow != null) {
                val observer = view.viewTreeObserver
                if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
                onWindow(generation, view, false)
            }
        }
    }
}

/** A captured click from a detached, obscured or superseded window is not consent. */
@Composable
internal fun externalOwnerClick(
    generation: Long?,
    canClick: ((Long, View) -> Boolean)?,
    action: () -> Unit,
): () -> Unit {
    val view = LocalView.current
    return {
        if (canClick == null || (generation != null && canClick(generation, view))) action()
    }
}
