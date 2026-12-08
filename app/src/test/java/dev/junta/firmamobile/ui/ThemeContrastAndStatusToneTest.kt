package dev.junta.firmamobile.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.junta.firmamobile.ui.theme.JuntaDarkColorScheme
import dev.junta.firmamobile.ui.theme.JuntaLightColorScheme
import dev.junta.firmamobile.ui.theme.themeContrastRatio
import dev.junta.firmamobile.ui.theme.themeLuminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastAndStatusToneTest {
    @Test
    fun normalTextMeetsAaOnActualMaterialRolesInBothSchemes() {
        for ((name, scheme) in listOf("light" to JuntaLightColorScheme, "dark" to JuntaDarkColorScheme)) {
            val pairs = with(scheme) {
                mapOf(
                    "onBackground" to (onBackground to background),
                    "onSurface" to (onSurface to surface),
                    "onSurfaceVariant" to (onSurfaceVariant to surfaceVariant),
                    "onPrimary" to (onPrimary to primary),
                    "onSecondary" to (onSecondary to secondary),
                    "onPrimaryContainer" to (onPrimaryContainer to primaryContainer),
                    "onError" to (onError to error),
                    "onErrorContainer" to (onErrorContainer to errorContainer),
                    "notice title" to (onSurface to surfaceContainerHigh),
                    "notice body" to (onSurfaceVariant to surfaceContainerHigh),
                    "dialog body" to (onSurfaceVariant to surfaceContainerHighest),
                )
            }
            for ((role, pair) in pairs) {
                val ratio = themeContrastRatio(pair.first.argb(), pair.second.argb())
                assertTrue("$name $role: $ratio", ratio >= 4.5)
            }
        }
    }

    @Test
    fun darkSurfacesHaveOrderedAndSeparatedLuminance() {
        val scheme: ColorScheme = JuntaDarkColorScheme
        val ramp = with(scheme) {
            listOf(background, surface, surfaceContainerHigh, surfaceContainerHighest, outlineVariant, outline)
        }
        for ((lower, higher) in ramp.zipWithNext()) {
            assertTrue(themeLuminance(lower.argb()) < themeLuminance(higher.argb()))
            assertTrue(themeContrastRatio(lower.argb(), higher.argb()) >= 1.15)
        }
        assertTrue(themeContrastRatio(scheme.outline.argb(), scheme.surfaceContainerHighest.argb()) >= 3.0)
    }

    @Test
    fun everyNavigationToneHasAnExplicitStatusMeaning() {
        val expected = mapOf(
            JuntaTone.CORAL to FirmaLedState.ALERT,
            JuntaTone.MINT to FirmaLedState.ON,
            JuntaTone.VIOLET to FirmaLedState.OFF,
            JuntaTone.SAFFRON to FirmaLedState.WARN,
            JuntaTone.SKY to FirmaLedState.BUSY,
            JuntaTone.ROSE to FirmaLedState.OFF,
        )
        assertEquals(JuntaTone.entries.toSet(), expected.keys)
        for (tone in JuntaTone.entries) {
            assertEquals(tone.name, expected.getValue(tone), tone.statusLedState())
        }
    }

    private fun Color.argb(): Long = toArgb().toLong() and 0xFFFFFFFFL
}
