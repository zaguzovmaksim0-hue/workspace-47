package dev.junta.firmamobile.ui.expat

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.ui.IndustrialBrowserTopBar
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.ui.troubleshooter.PortalAdvice
import dev.junta.firmamobile.ui.troubleshooter.PortalSignal
import org.junit.Assert.assertEquals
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
    fun actualToolbarOpensBothToolsAndUsesOnlyTheExplicitCertificateCallback() = show {
        openMenu()
        rule.onNodeWithTag("expat-menu").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("expat-search").assertIsDisplayed()
        rule.onNodeWithTag("portal-help-menu").assertDoesNotExist()
        rule.onNodeWithTag("expat-close").performClick()
        openMenu()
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
        openMenu()
        rule.onNodeWithTag("portal-help-menu").assertDoesNotExist()
        rule.onNodeWithTag("expat-menu").assertDoesNotExist()
        rule.onNodeWithText("Cambiar certificado").performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<String>(), changes)
        assertEquals(0, probes)
    }

    private fun openMenu() {
        rule.onNodeWithContentDescription("Más opciones").performClick()
    }

    private fun show(check: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(component)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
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
            rule.waitUntil(10_000) {
                rule.onAllNodesWithTag("portal-help-shortcut").fetchSemanticsNodes().isNotEmpty()
            }
            rule.runOnIdle { signal.value = PortalSignal.NONE }
            check()
        }
    }
}
