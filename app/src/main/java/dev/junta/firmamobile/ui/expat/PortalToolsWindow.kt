package dev.junta.firmamobile.ui.expat

/** Browser-local identity, with no page URL, DOM data or certificate. */
internal data class PortalToolsWindow(val primary: Boolean, val epoch: Long, val generation: Int) {
    fun current(now: Long, version: Int): Boolean = primary && epoch == now && generation == version
}
