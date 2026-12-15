package dev.junta.firmamobile.ui.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w412dp-h844dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ShellChromeAdaptiveTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun widthsAndZoomKeepTabsStationaryAndActionsSeparate() {
        var width by mutableStateOf(320)
        var scale by mutableStateOf(1f)
        var active by mutableStateOf(FirmaTab.Home)
        val controls = ShellControls(AppAppearance(), dark = false, saveFailed = false, setSheet = {}) {}
        val frame = FirmaShellState(CertificateUiState.NoCertificate(), FirmaTab.Home, false, false)
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalReduceMotion provides true,
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(width.dp)) {
                        ShellHeader(frame, controls)
                        ShellDock(active) { active = it }
                    }
                }
            }
        }
        // Previously a hard 322dp inner-width threshold hid all four names on a 320dp phone.
        listOf("Inicio", "Portales", "Documentos", "Asistente").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
        for (size in listOf(320, 360, 412)) {
            for (zoom in listOf(1f, 1.4f, 2f)) {
                rule.runOnIdle { width = size; scale = zoom }
                rule.onNodeWithTag("jfm-brand-title", useUnmergedTree = true).assertIsDisplayed()
                    .assert(SemanticsMatcher.expectValue(SemanticsPropertiesAndroid.TestTagsAsResourceId, true))
                val actions = listOf("shell-theme", "shell-language", "shell-settings").map { target(it) }
                val tabs = FirmaTab.entries.map { target("shell-tab-" + it.name) }
                for (row in listOf(actions, tabs)) {
                    assertTrue(row.zipWithNext().all { (a, b) -> a.right <= b.left })
                }
                val status = rule.onNodeWithTag("shell-status").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(status.right <= actions.first().left)
                val next = if (active == FirmaTab.Home) FirmaTab.Documents else FirmaTab.Home
                rule.onNodeWithTag("shell-tab-" + next.name).performClick().assertIsSelected()
                assertEquals(tabs, FirmaTab.entries.map { target("shell-tab-" + it.name) })
            }
        }
    }

    private fun target(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed()
        .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
}
