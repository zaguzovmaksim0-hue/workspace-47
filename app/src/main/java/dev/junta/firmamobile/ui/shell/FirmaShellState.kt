package dev.junta.firmamobile.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.CertificateUiState
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.delay

internal enum class FirmaTab(val title: Int, val icon: Int) {
    Home(R.string.v15_shell_home, R.drawable.ic_ui_v15_shell_home),
    Portals(R.string.v15_shell_portals, R.drawable.ic_ui_globe),
    Documents(R.string.v15_shell_documents, R.drawable.ic_ui_document),
    Assistant(R.string.v15_shell_assistant, R.drawable.ic_ui_v15_shell_compass),
}

internal class ShellFavorite(val label: String, val open: () -> Unit)

internal class FirmaShellState(
    val certificate: CertificateUiState,
    val tab: FirmaTab,
    val browserVisible: Boolean,
    val operationActive: Boolean,
    val expiresAt: Instant? = null,
    val favorites: List<ShellFavorite> = emptyList(),
) {
    fun showDock(imeVisible: Boolean): Boolean = !browserVisible && !imeVisible

    val canChooseLanguage: Boolean
        get() = !browserVisible && !operationActive && when (certificate) {
            CertificateUiState.LoadingReference, is CertificateUiState.Unlocking -> false
            is CertificateUiState.Locked -> !certificate.revocationPending && certificate.choices.isEmpty()
            else -> true
        }
}

internal class FirmaShellSlots(
    val certificateHealth: (@Composable (CertificateUiState) -> Unit)? = null,
    val dnie: (@Composable () -> Unit)? = null,
    val maintenance: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    val refreshUnlock: ((CertificateUiState.Unlocked) -> Unit)? = null,
)

internal val LocalShellSlots = staticCompositionLocalOf<FirmaShellSlots?> { null }
internal val LocalFavorites = compositionLocalOf<List<ShellFavorite>> { emptyList() }
internal val LocalCountdownClock = staticCompositionLocalOf { Clock.systemUTC() }
internal val LocalCountdown = compositionLocalOf<State<String?>?> { null }

private const val SECONDS_PER_MINUTE = 60
private const val MINUTES_PER_HOUR = 60
private const val TICK_MILLIS = 1_000L

/** This is a display only. Neither navigation nor recomposition can mint or extend an unlock lease. */
internal fun countdown(now: Instant, expiresAt: Instant?): String? {
    if (expiresAt == null) return null
    val remaining = Duration.between(now, expiresAt)
    val seconds = (remaining.seconds + if (remaining.nano == 0) 0 else 1).coerceAtLeast(0)
    val minutes = seconds / SECONDS_PER_MINUTE
    val tail = seconds % SECONDS_PER_MINUTE
    return if (minutes < MINUTES_PER_HOUR) {
        String.format(Locale.ROOT, "%02d:%02d", minutes, tail)
    } else {
        String.format(Locale.ROOT, "%02d:%02d:%02d", minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR, tail)
    }
}

@Composable
internal fun rememberCountdown(expiresAt: Instant?): State<String?> {
    val clock = LocalCountdownClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return androidx.compose.runtime.key(expiresAt, lifecycle, clock) {
        produceState(countdown(clock.instant(), expiresAt)) {
            if (expiresAt != null) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    do {
                        val now = clock.instant()
                        value = countdown(now, expiresAt)
                        if (!now.isBefore(expiresAt)) break
                        delay(Duration.between(now, expiresAt).toMillis().coerceIn(1L, TICK_MILLIS))
                    } while (true)
                }
            }
        }
    }
}
