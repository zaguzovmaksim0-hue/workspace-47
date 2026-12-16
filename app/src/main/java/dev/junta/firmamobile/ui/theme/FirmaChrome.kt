package dev.junta.firmamobile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shell chrome stays on the same reading rail as the four root screens. */
internal object FirmaChrome {
    val gutter = 16.dp
    val touch = 48.dp
    val mark = 38.dp
    val tray = RoundedCornerShape(24.dp)
    val dock = RoundedCornerShape(33.dp)
    val tab = RoundedCornerShape(26.dp)

    val masthead: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium.copy(
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.65).sp,
        )

    val caption: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.labelMedium.copy(
            fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum",
        )

    val tabLabel: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.labelSmall.copy(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.sp,
        )
}
