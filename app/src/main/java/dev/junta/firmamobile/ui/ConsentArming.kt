package dev.junta.firmamobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

internal const val CONSENT_ARM_DELAY_MS = 600L

@Composable
internal fun rememberConsentArmed(key: Any): Boolean {
    var armed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        val startedAt = withFrameNanos { it }
        while (!withFrameNanos { now -> consentIntervalElapsed(startedAt, now) }) {
            // Wait for the next presentation frame; a new request gets a new unarmed state.
        }
        armed = true
    }
    return armed
}

internal fun consentIntervalElapsed(startedAt: Long, now: Long): Boolean =
    now >= startedAt && now - startedAt >= CONSENT_ARM_DELAY_MS * 1_000_000L
