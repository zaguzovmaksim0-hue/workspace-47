package dev.junta.firmamobile.ui.polish

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/** Outcome of attempting tactile feedback for a cryptographic stamp confirmation. */
enum class CryptoStampHapticResult {
    /** Played rich multi-primitive composition via [VibrationEffect.startComposition]. */
    COMPOSITION,

    /** Played a single one-shot vibration fallback on older APIs or simpler motors. */
    ONE_SHOT,

    /** Fell back to [View.performHapticFeedback] (does not require VIBRATE permission). */
    VIEW_CONFIRM,

    /** No haptic actuator or view feedback path was available; safely skipped. */
    NONE,
}

/**
 * Safe Android haptic feedback helper for the cryptographic stamp confirmation.
 *
 * Uses [VibrationEffect.startComposition] on API 30+ (`PRIMITIVE_QUICK_RISE` ->
 * `PRIMITIVE_THUD` on API 31+ / `PRIMITIVE_CLICK` on API 30 -> `PRIMITIVE_TICK`)
 * with graceful fallback to one-shot vibration or [HapticFeedbackConstants.CONFIRM]
 * when hardware, API level, or permissions do not support rich compositions.
 * Never throws if the vibrator service is absent or restricted.
 */
object CryptoStampHaptics {

    private const val QUICK_RISE_SCALE = 0.55f
    private const val THUD_SCALE = 0.95f
    private const val THUD_DELAY_MS = 20
    private const val TICK_SCALE = 0.65f
    private const val TICK_DELAY_MS = 35
    private const val FALLBACK_ONE_SHOT_MS = 32L

    /**
     * Plays the tactile crypto-stamp signature pattern if supported, falling back
     * gracefully without throwing on missing hardware or missing `VIBRATE` permission.
     */
    fun performStamp(
        context: Context,
        view: View? = null,
        reduceMotion: Boolean = false,
    ): CryptoStampHapticResult {
        if (reduceMotion || !ValueAnimator.areAnimatorsEnabled() || view?.isHapticFeedbackEnabled == false) {
            return CryptoStampHapticResult.NONE
        }
        val vibrator = resolveVibrator(context)
        val result = if (vibrator != null && hasVibratePermission(context)) {
            vibrateWithHardware(vibrator)
        } else CryptoStampHapticResult.NONE
        return if (result == CryptoStampHapticResult.NONE) performViewFallback(view) else result
    }

    private fun resolveVibrator(context: Context): Vibrator? = runCatching {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        vibrator?.takeIf { it.hasVibrator() }
    }.getOrNull()

    private fun hasVibratePermission(context: Context): Boolean = runCatching {
        ContextCompat.checkSelfPermission(context, Manifest.permission.VIBRATE) ==
            PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    @SuppressLint("MissingPermission") // Checked by hasVibratePermission and guarded by runCatching.
    private fun vibrateWithHardware(vibrator: Vibrator): CryptoStampHapticResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val composed = buildStampComposition(vibrator)
            if (composed != null) {
                val played = runCatching { vibrator.vibrate(composed) }.isSuccess
                if (played) return CryptoStampHapticResult.COMPOSITION
            }
        }

        val oneShotPlayed = runCatching {
            val effect = VibrationEffect.createOneShot(
                FALLBACK_ONE_SHOT_MS,
                VibrationEffect.DEFAULT_AMPLITUDE,
            )
            vibrator.vibrate(effect)
        }.isSuccess

        return if (oneShotPlayed) CryptoStampHapticResult.ONE_SHOT else CryptoStampHapticResult.NONE
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildStampComposition(vibrator: Vibrator): VibrationEffect? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_THUD,
                VibrationEffect.Composition.PRIMITIVE_TICK,
            )
        ) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, QUICK_RISE_SCALE)
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_THUD,
                    THUD_SCALE,
                    THUD_DELAY_MS,
                )
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    TICK_SCALE,
                    TICK_DELAY_MS,
                )
                .compose()
        } else if (vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_TICK,
            )
        ) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, QUICK_RISE_SCALE)
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                    THUD_SCALE,
                    THUD_DELAY_MS,
                )
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    TICK_SCALE,
                    TICK_DELAY_MS,
                )
                .compose()
        } else {
            null
        }
    }.getOrNull()

    private fun performViewFallback(view: View?): CryptoStampHapticResult {
        if (view == null) return CryptoStampHapticResult.NONE
        val feedbackConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        val performed = runCatching { view.performHapticFeedback(feedbackConstant) }.getOrDefault(false)
        return if (performed) CryptoStampHapticResult.VIEW_CONFIRM else CryptoStampHapticResult.NONE
    }
}
