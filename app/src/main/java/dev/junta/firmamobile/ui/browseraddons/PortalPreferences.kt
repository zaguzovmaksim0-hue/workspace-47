package dev.junta.firmamobile.ui.browseraddons

import android.os.SystemClock
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.Snackbar
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.R
import dev.junta.firmamobile.sessionwatch.SessionEvent
import dev.junta.firmamobile.sessionwatch.SessionLimits
import dev.junta.firmamobile.sessionwatch.SessionPhase
import dev.junta.firmamobile.sessionwatch.SessionPortal
import dev.junta.firmamobile.sessionwatch.SessionWatch
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

internal data class PortalPreferences(val reduceMotion: Boolean = true, val unlockExpiresAt: Instant? = null)
internal val LocalPortalPreferences = staticCompositionLocalOf { PortalPreferences() }

/** The app's unlock lease is observable; agency cookie lifetimes are not. Never invent a server TTL. */
internal fun unlockWatch(portal: SessionPortal, deadline: Instant, now: Instant, elapsed: Long): SessionWatch {
    val remaining = Duration.between(now, deadline).coerceIn(Duration.ZERO, Duration.ofDays(1)).toMillis()
    return SessionWatch.start(portal, elapsed, SessionLimits(absoluteRemainingMs = remaining))
}

@Composable
internal fun PortalUnlockReminder(address: String) {
    val deadline = LocalPortalPreferences.current.unlockExpiresAt
    val portal = SessionPortal.fromPage(address)
    if (deadline == null || portal == null) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var dismissed by remember(deadline, portal) { mutableStateOf(false) }
    if (dismissed) return
    var watch by remember(deadline, portal) {
        mutableStateOf(unlockWatch(portal, deadline, Instant.now(), SystemClock.elapsedRealtime()))
    }
    DisposableEffect(lifecycle, deadline, portal) {
        val observer = LifecycleEventObserver { _, event ->
            val signal = when (event) {
                Lifecycle.Event.ON_PAUSE -> SessionEvent.Pause
                Lifecycle.Event.ON_RESUME -> SessionEvent.Resume
                else -> null
            }
            if (signal != null) watch = watch.update(watch.session, SystemClock.elapsedRealtime(), signal)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(watch) {
        val wait = watch.nextChangeInMs ?: return@LaunchedEffect
        delay(wait)
        watch = watch.update(watch.session, SystemClock.elapsedRealtime())
    }
    if (watch.shouldWarn) {
        val label = if (watch.phase == SessionPhase.EXPIRED) {
            R.string.v15_portal_timeout_check
        } else {
            R.string.v15_portal_timeout
        }
        Snackbar(
            modifier = Modifier.testTag("portal-unlock-warning").semantics { liveRegion = LiveRegionMode.Polite },
            action = {
                TextButton(onClick = { dismissed = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.close), color = MaterialTheme.colorScheme.inverseOnSurface)
                }
            },
        ) { Text(stringResource(label)) }
    }
}
