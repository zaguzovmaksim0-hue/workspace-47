package dev.junta.firmamobile.ui.troubleshooter

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class PortalProblem { ACCESS, POPUP, MOBILE, SIGNED, CERTIFICATE }

internal enum class PortalSignal(val suggestion: PortalProblem?) {
    NONE(null),
    ACCESS(PortalProblem.ACCESS),
    CERTIFICATE(PortalProblem.CERTIFICATE),
    TRANSPORT(PortalProblem.CERTIFICATE),
}

/** Only categorical facts leave the browser. Do not infer a particular 403 from mixed 401/403 state. */
internal fun portalSignal(signIn: Boolean, certificate: Boolean, transport: Boolean): PortalSignal = when {
    transport -> PortalSignal.TRANSPORT
    certificate -> PortalSignal.CERTIFICATE
    signIn -> PortalSignal.ACCESS
    else -> PortalSignal.NONE
}

/** Re-sample the browser's idle check at the instant of the tap. No authority by default. */
internal class PortalAdvice(
    val signal: PortalSignal = PortalSignal.NONE,
    private val idle: () -> Boolean = { false },
) {
    fun pickerAllowed(): Boolean = signal != PortalSignal.TRANSPORT && idle()
}

/** Each presentation has a new identity, even when it shows the same problem. */
internal class GuideStep(val problem: PortalProblem? = null, val unavailable: Boolean = false)

internal class PortalGuideState {
    var step by mutableStateOf<GuideStep?>(null)
        private set

    fun show(problem: PortalProblem? = null) {
        step = GuideStep(problem)
    }

    fun choose(expected: GuideStep, problem: PortalProblem?) {
        if (step === expected) show(problem)
    }

    fun close() {
        step = null
    }

    fun requestPicker(expected: GuideStep, allowed: () -> Boolean, openPicker: () -> Unit) {
        if (step !== expected || expected.problem != PortalProblem.CERTIFICATE) return
        step = null
        if (allowed()) openPicker() else step = GuideStep(PortalProblem.CERTIFICATE, unavailable = true)
    }
}
