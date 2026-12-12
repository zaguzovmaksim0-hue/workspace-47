package dev.junta.firmamobile.ui.expat

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.ui.BROWSER_ADDRESS_LABEL_TAG
import dev.junta.firmamobile.ui.IndustrialBrowserTopBar
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.ui.troubleshooter.PortalAdvice
import dev.junta.firmamobile.ui.troubleshooter.PortalSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortalChromeSurfaceTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val primary = mutableStateOf(true)
    private val signal = mutableStateOf(PortalSignal.ACCESS)
    private val changes = mutableListOf<String>()
    private var probes = 0

    @Test
    @Config(sdk = [35], qualifiers = "es-rES-w480dp-h800dp-mdpi")
    fun actualToolbarOpensBothToolsAndUsesOnlyTheExplicitCertificateCallback() = show {
        val more = rule.onNodeWithContentDescription("Más opciones").getBoundsInRoot()
        val tools = rule.onNodeWithTag("portal-tools").assertIsDisplayed().getBoundsInRoot()
        assertTrue(tools.width >= 48.dp && tools.height >= 48.dp)
        assertTrue(more.right <= tools.left && tools.right <= 480.dp)
        openTools()
        rule.onNodeWithTag("expat-menu").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("expat-search").assertIsDisplayed()
        rule.onNodeWithTag("portal-help-menu").assertDoesNotExist()
        rule.onNodeWithTag("expat-close").performClick()
        openTools()
        rule.onNodeWithTag("portal-help-menu").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("expat-menu").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-CERTIFICATE").performScrollTo().performClick()
        assertEquals(emptyList<String>(), changes)
        rule.onNodeWithTag("portal-help-picker").performScrollTo().performClick()
        assertEquals(listOf("choose"), changes)
        assertEquals(0, probes)
    }

    @Test
    fun nestedWindowDoesNotInheritNewToolsOrLoseTheOldMenu() = show {
        rule.runOnIdle { primary.value = false }
        rule.onNodeWithTag("portal-tools").assertDoesNotExist()
        openMenu()
        rule.onNodeWithTag("portal-help-menu").assertDoesNotExist()
        rule.onNodeWithTag("expat-menu").assertDoesNotExist()
        rule.onNodeWithText("Cambiar certificado").performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<String>(), changes)
        assertEquals(0, probes)
    }

    @Test
    fun compactToolbarKeepsHostTextAndEachOriginalActionReachableAtDoubleTextSize() = show(2f) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(BROWSER_ADDRESS_LABEL_TAG).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val visible = layout.getLineEnd(0, visibleEnd = true)
        assertTrue("An address cannot become a lone ellipsis", visible > 0)
        val tools = rule.onNodeWithTag("portal-tools").assertIsDisplayed().getBoundsInRoot()
        assertTrue(tools.width >= 48.dp && tools.height >= 48.dp)
        assertTrue(tools.left >= 0.dp && tools.right <= 320.dp)
        assertTrue(layout.size.width >= 64)
        assertTrue(rule.onNodeWithContentDescription("Más opciones").getBoundsInRoot().bottom <= tools.top)
        val original = listOf("Atrás", "Inicio de la aplicación", "Recargar", "Más opciones")
        for (description in original) {
            val button = rule.onNodeWithContentDescription(description).assertIsDisplayed()
            val bounds = button.getBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            assertTrue(bounds.right <= tools.left || bounds.bottom <= tools.top)
            button.performClick()
        }
        rule.onNodeWithText("Cambiar certificado").performScrollTo().performClick()
        assertEquals(listOf("back", "home", "reload", "choose"), changes)
        openTools()
        rule.onNodeWithTag("portal-help-menu").performScrollTo().performClick()
        rule.onNodeWithTag("portal-help-close").performClick()
        assertEquals(0, probes)
    }

    private fun openTools() {
        rule.onNodeWithTag("portal-tools").assertIsDisplayed().performClick()
    }

    private fun openMenu() {
        rule.onNodeWithContentDescription("Más opciones").performClick()
    }

    private fun show(scale: Float = 1f, check: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(component)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
                        val density = Density(LocalDensity.current.density, scale)
                        CompositionLocalProvider(LocalDensity provides density) {
                            PortalToolsHost(
                                PortalToolsWindow(primary.value, 1L, 0),
                                source = { probes++; null },
                                advice = PortalAdvice(signal.value) { true },
                            ) {
                                Column {
                                    IndustrialBrowserTopBar(
                                        host = "portal.test.invalid",
                                        onBack = { changes += "back" },
                                        onHome = { changes += "home" },
                                        onReload = { changes += "reload" },
                                        onChangeCertificate = { changes += "choose" },
                                        onLockCertificate = { changes += "lock" },
                                        onClearCurrentSiteRequested = { changes += "site" },
                                        onClearSessionRequested = { changes += "session" },
                                        onDeleteAllBrowserDataRequested = { changes += "all" },
                                        onOpenInBrowser = { changes += "external" },
                                        onShowSiteInformation = { changes += "info" },
                                        onToggleDesktopSite = { changes += "desktop" },
                                    )
                                    PortalHelpShortcut()
                                }
                            }
                        }
                    }
                }
            }
            rule.waitUntil(10_000) {
                rule.onAllNodesWithTag("portal-help-shortcut").fetchSemanticsNodes().isNotEmpty()
            }
            rule.runOnIdle { signal.value = PortalSignal.NONE }
            check()
        }
    }
}
