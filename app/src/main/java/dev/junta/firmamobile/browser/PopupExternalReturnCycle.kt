package dev.junta.firmamobile.browser

/**
 * Root-owned lifecycle authority. Android dispatches all STOP callbacks before
 * the next START dispatch; observers may run in either order. The first
 * observer delegates the transition here, all others read its cached outcome.
 * The callbacks address the Activity's exact current WebView and epoch.
 * No frame can independently mark departure or consume the return.
 */
internal class PopupExternalReturnCycle {
    private var stopped = false
    private var departed = false
    private var returned = false

    fun onStop(markDeparture: () -> Boolean): Boolean {
        if (!stopped) {
            stopped = true
            returned = false
            departed = markDeparture()
        }
        return departed
    }

    fun onStart(consumeReturn: () -> Boolean): Boolean {
        if (stopped) {
            stopped = false
            returned = departed && consumeReturn()
            departed = false
        }
        return returned
    }
}
