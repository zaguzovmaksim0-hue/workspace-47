package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R

/** Guidance describes the current request, not the presence of an installed application. */
internal enum class ExternalHandoffNextStep(val message: Int?) {
    CONTACT(null),
    RETURN_TO_PAGE(R.string.wave18_handoff_return),
    UNAVAILABLE_WEB(R.string.wave18_handoff_unavailable_web),
    UNAVAILABLE_CANCEL(R.string.wave18_handoff_unavailable_cancel),
}

internal fun externalHandoffNextStep(
    kind: HandoffAppKind,
    canOpenApp: Boolean,
    hasFallback: Boolean,
): ExternalHandoffNextStep = when {
    !canOpenApp && hasFallback -> ExternalHandoffNextStep.UNAVAILABLE_WEB
    !canOpenApp -> ExternalHandoffNextStep.UNAVAILABLE_CANCEL
    kind == HandoffAppKind.OTHER -> ExternalHandoffNextStep.RETURN_TO_PAGE
    else -> ExternalHandoffNextStep.CONTACT
}
