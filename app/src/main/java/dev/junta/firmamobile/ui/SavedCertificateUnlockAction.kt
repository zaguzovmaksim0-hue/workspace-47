package dev.junta.firmamobile.ui

import android.os.Build
import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

// Compose entry points use PascalCase.
@Suppress("FunctionNaming")
@Composable
internal fun SavedCertificateUnlockAction(onRestore: (() -> Unit)?, enabled: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (onRestore != null) {
            val taps = remember(enabled) { SavedUnlockTapGate() }
            DisposableEffect(taps) { onDispose(taps::close) }
            Spacer(modifier = Modifier.height(8.dp))
            HomeAccessLink(
                label = R.string.certificate_restore_saved,
                icon = R.drawable.ic_ui_shield,
                onClick = { if (enabled && taps.accept()) onRestore() },
                enabled = enabled,
                modifier = Modifier.testTag("home-restore-access"),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.certificate_auth_help),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.certificate_auth_unsupported),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Coalesce a platform double tap without permanently disabling retry after a cancelled unlock. */
internal class SavedUnlockTapGate(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val intervalMillis: Long = ViewConfiguration.getDoubleTapTimeout().toLong(),
) {
    private var lastAccepted: Long? = null
    private var active = true

    fun accept(): Boolean {
        val current = now()
        val previous = lastAccepted
        if (!active || current < 0) return false
        val accepted = previous == null || current - previous >= intervalMillis
        if (accepted) lastAccepted = current
        return accepted
    }

    fun close() { active = false }
}
