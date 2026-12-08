package dev.junta.firmamobile.ui

/** Presentation decision only. It must never own a WebView, navigation, or page state. */
internal object BrowserViewportPolicy {
    private const val SHORT_PORTRAIT_DP = 320
    private const val SHORT_LANDSCAPE_DP = 416
    private const val LARGE_TEXT_EXTRA_DP = 64
    private const val MAX_FONT_SCALE = 2f

    fun compact(availableHeightDp: Int, fontScale: Float, landscape: Boolean, imeVisible: Boolean): Boolean {
        val base = if (landscape) SHORT_LANDSCAPE_DP else SHORT_PORTRAIT_DP
        val scale = if (fontScale.isFinite()) fontScale.coerceIn(1f, MAX_FONT_SCALE) else 1f
        return imeVisible || availableHeightDp <= base + (scale - 1f) * LARGE_TEXT_EXTRA_DP
    }
}
