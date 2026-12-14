package dev.junta.firmamobile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Shell chrome stays on the same reading rail as the four root screens. */
internal object FirmaChrome {
    val gutter = 16.dp
    val touch = 48.dp
    val mark = 38.dp
    val tray = RoundedCornerShape(24.dp)
    val dock = RoundedCornerShape(26.dp)
    val tab = RoundedCornerShape(22.dp)
}
