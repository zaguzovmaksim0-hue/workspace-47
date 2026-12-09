package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import dev.junta.firmamobile.R
import dev.junta.firmamobile.profile.CompatibilityStatus

@StringRes
internal fun compatibilityStatusLabelRes(status: CompatibilityStatus): Int = when (status) {
    CompatibilityStatus.VERIFIED_E2E -> R.string.compatibility_status_verified_e2e
    CompatibilityStatus.VERIFIED_CONTRACT -> R.string.wave14_status_checked
    CompatibilityStatus.EXPERIMENTAL -> R.string.wave14_status_trial
    CompatibilityStatus.BROWSE_ONLY -> R.string.wave14_status_browse
    CompatibilityStatus.UNSUPPORTED -> R.string.compatibility_status_unsupported
}
