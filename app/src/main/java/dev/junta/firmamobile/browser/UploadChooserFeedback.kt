package dev.junta.firmamobile.browser

import dev.junta.firmamobile.R

/** A reason known by the chooser, not inferred from a null WebView callback. */
internal sealed interface UploadChooserOutcome {
    data object Cancelled : UploadChooserOutcome
    data class TooManyFiles(val max: Int = DEFAULT_MAX_FILES) : UploadChooserOutcome {
        init {
            require(max > 0)
        }
    }
    data object UnreadableProviderFile : UploadChooserOutcome
    data object UnsupportedMode : UploadChooserOutcome
    data object PickerUnavailable : UploadChooserOutcome
    data object Busy : UploadChooserOutcome
}

private const val DEFAULT_MAX_FILES = 32

/** The optional file limit is the only formatting argument. No file name or provider URI is needed. */
internal class UploadChooserFeedback private constructor(val messageRes: Int, val maxFiles: Int? = null) {
    companion object {
        fun from(outcome: UploadChooserOutcome): UploadChooserFeedback? = when (outcome) {
            UploadChooserOutcome.Cancelled -> null
            is UploadChooserOutcome.TooManyFiles -> UploadChooserFeedback(R.string.wave13_upload_too_many, outcome.max)
            UploadChooserOutcome.UnreadableProviderFile -> UploadChooserFeedback(R.string.wave13_upload_unreadable)
            UploadChooserOutcome.UnsupportedMode -> UploadChooserFeedback(R.string.wave13_upload_unsupported)
            UploadChooserOutcome.PickerUnavailable -> UploadChooserFeedback(R.string.wave13_upload_picker_unavailable)
            UploadChooserOutcome.Busy -> UploadChooserFeedback(R.string.wave13_upload_busy)
        }
    }
}
