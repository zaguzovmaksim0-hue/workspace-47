package dev.junta.firmamobile.ui.offlineverification

import androidx.annotation.StringRes
import dev.junta.firmamobile.R

/** Visual category only: always derive it from the conservative, effective result, never from a signer count. */
internal enum class OfflineVerdictTone(@StringRes val titleRes: Int) {
    VERIFIED(R.string.wave11_verdict_checked),
    INVALID(R.string.wave11_verdict_invalid),
    ACTION_REQUIRED(R.string.wave11_verdict_action),
    NOT_CHECKED(R.string.wave11_verdict_unavailable);

    companion object {
        fun from(outcome: OfflineVerificationOutcome): OfflineVerdictTone = when (outcome) {
            OfflineVerificationOutcome.VERIFIED -> VERIFIED
            OfflineVerificationOutcome.INVALID -> INVALID
            OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED -> ACTION_REQUIRED
            OfflineVerificationOutcome.UNSUPPORTED, OfflineVerificationOutcome.LIMIT_EXCEEDED,
            OfflineVerificationOutcome.READ_FAILED -> NOT_CHECKED
        }
    }
}
