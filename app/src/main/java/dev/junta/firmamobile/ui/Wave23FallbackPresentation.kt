package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt

internal enum class Wave23FallbackAction(val labelResource: Int) {
    CLOSE(R.string.native_afirma_close),
    OPEN_OFFICIAL(R.string.native_afirma_official),
}

internal data class Wave23FallbackPresentation(
    val primary: Wave23FallbackAction,
    val secondary: Wave23FallbackAction?,
    val guidanceResource: Int,
)

/** A valid unsupported request can be handed off only by an explicit user action. */
internal fun wave23FallbackPresentation(prompt: AfirmaFallbackPrompt): Wave23FallbackPresentation = when {
    prompt.invalid -> Wave23FallbackPresentation(
        Wave23FallbackAction.CLOSE,
        null,
        R.string.wave23_fallback_retry_invalid,
    )
    prompt.reason == "native_operation_unavailable" -> Wave23FallbackPresentation(
        Wave23FallbackAction.CLOSE,
        Wave23FallbackAction.OPEN_OFFICIAL,
        R.string.wave23_fallback_retry_native,
    )
    else -> Wave23FallbackPresentation(
        Wave23FallbackAction.OPEN_OFFICIAL,
        Wave23FallbackAction.CLOSE,
        R.string.wave23_fallback_try_official,
    )
}
