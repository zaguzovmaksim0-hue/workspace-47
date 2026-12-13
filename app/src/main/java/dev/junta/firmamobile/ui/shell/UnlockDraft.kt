package dev.junta.firmamobile.ui.shell

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.certificate.StoredCertificateReference
import java.nio.CharBuffer
import kotlinx.coroutines.delay

private const val ACCESS_REVIEW_MILLIS = 120_000L

/** Never saved. The duration can outlive a screen, but a password or a pending confirmation cannot. */
internal class UnlockDraft {
    val input = TextFieldState()
    var revealed by mutableStateOf(false)
    var reviewing by mutableStateOf(false)
        private set

    private var pending: CharArray? = null

    fun review() {
        revealed = false
        if (reviewing || input.text.isEmpty()) return
        pending = CharArray(input.text.length) { index -> input.text[index] }
        input.clearText()
        reviewing = true
    }

    fun edit() {
        val chars = takePassword() ?: return
        try {
            input.edit { replace(0, length, CharBuffer.wrap(chars)) }
        } finally {
            chars.fill(Char.MIN_VALUE)
        }
    }

    fun clear() {
        pending?.fill(Char.MIN_VALUE)
        pending = null
        reviewing = false
        revealed = false
        input.clearText()
    }

    /** Only the explicit confirmation consumes the password, once. The receiver owns and erases the array. */
    fun takePassword(): CharArray? {
        if (!reviewing) return null
        val chars = pending
        pending = null
        reviewing = false
        return chars
    }
}

@Composable
internal fun rememberUnlockDraft(reference: StoredCertificateReference, enabled: Boolean): UnlockDraft {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val draft = remember(reference.uri, reference.selectedCertificateSha256, enabled) { UnlockDraft() }
    DisposableEffect(draft, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) draft.clear()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            draft.clear()
        }
    }
    LaunchedEffect(draft, draft.reviewing) {
        if (draft.reviewing) {
            delay(ACCESS_REVIEW_MILLIS)
            draft.clear()
        }
    }
    return draft
}
