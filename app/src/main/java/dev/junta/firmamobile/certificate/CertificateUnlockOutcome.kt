package dev.junta.firmamobile.certificate

import android.hardware.biometrics.BiometricPrompt
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.annotation.StringRes
import dev.junta.firmamobile.R

/** An error callback can never grant access; even error code zero is not proof of authentication. */
enum class CertificateUnlockOutcome(@get:StringRes val message: Int) {
    Authenticated(R.string.wave15_unlock_authenticated),
    UserCancelled(R.string.wave15_unlock_cancelled),
    BiometricNotEnrolled(R.string.wave15_unlock_not_enrolled),
    BiometricLockout(R.string.wave15_unlock_lockout),
    KeyInvalidated(R.string.wave15_unlock_key_invalidated),
    HardwareUnavailable(R.string.wave15_unlock_unavailable),
    TemporarilyUnavailable(R.string.wave15_unlock_unavailable),
    UnexpectedFailure(R.string.wave15_unlock_retry);

    internal companion object {
        fun fromError(code: Int): CertificateUnlockOutcome = when (code) {
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> UserCancelled
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> BiometricNotEnrolled
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> TemporarilyUnavailable
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> BiometricLockout
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> HardwareUnavailable
            // System cancellation, vendor and unknown codes do not imply a user cancellation.
            else -> UnexpectedFailure
        }

        fun fromException(failure: Throwable): CertificateUnlockOutcome =
            if (generateSequence<Throwable>(failure) { it.cause }.take(MAX_CAUSE_DEPTH)
                    .any { it is KeyPermanentlyInvalidatedException }
            ) KeyInvalidated else UnexpectedFailure

        private const val MAX_CAUSE_DEPTH = 8
    }
}
