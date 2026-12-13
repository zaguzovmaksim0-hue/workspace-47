package dev.junta.firmamobile.ui.shell

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext

internal val LocalReduceMotion = staticCompositionLocalOf { false }

internal fun reduceMotion(requested: Boolean, systemEnabled: Boolean): Boolean = requested || !systemEnabled

/** The system switch remains authoritative even with a user-selected theme and during a live session. */
@Composable
internal fun rememberReduceMotion(requested: Boolean): Boolean {
    val resolver = LocalContext.current.contentResolver
    val setting = Settings.Global.ANIMATOR_DURATION_SCALE
    fun animationsEnabled() = ValueAnimator.areAnimatorsEnabled() &&
        Settings.Global.getFloat(resolver, setting, 1f) > 0f
    var enabled by remember(resolver) { mutableStateOf(animationsEnabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = animationsEnabled()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
        enabled = animationsEnabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduceMotion(requested, enabled)
}

internal object QuietHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}
