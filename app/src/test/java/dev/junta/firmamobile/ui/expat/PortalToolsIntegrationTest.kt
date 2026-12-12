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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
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
class PortalToolsIntegrationTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val generation = mutableStateOf(0)
    private val epoch = mutableStateOf(1L)
    private val primary = mutableStateOf(true)
    private val signal = mutableStateOf(PortalSignal.NONE)
    private val idle = mutableStateOf(true)
    private var menuDismissals = 0
    private var probes = 0
    private var changes = 0

    @Test
    fun menuAndErrorShortcutNeverCollectPageTextOrCarryAdviceAcrossNavigations() = show {
        rule.onNodeWithTag("portal-help-shortcut").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-menu").performClick()
        assertEquals(1, menuDismissals)
        rule.onNodeWithTag("portal-help-POPUP").performScrollTo().performClick()
        rule.onNodeWithTag("portal-help-second").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { epoch.value++; signal.value = PortalSignal.ACCESS }
        rule.onNodeWithTag("portal-help").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-shortcut").performClick()
        rule.onNodeWithText("Acceso denegado (401 o 403)").assertExists()
        rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
        rule.runOnIdle { generation.value++ }
        rule.onNodeWithTag("portal-help").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-shortcut").performClick()
        rule.runOnIdle { primary.value = false }
        rule.onNodeWithTag("portal-help").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-shortcut").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-menu").assertDoesNotExist()
        assertEquals(0, changes)
        assertEquals(0, probes)
    }

    @Test
    fun aStatusChangeCannotGrantConsentOrLeaveAStalePickerOnScreen() = show {
        rule.runOnIdle { signal.value = PortalSignal.CERTIFICATE }
        rule.onNodeWithTag("portal-help-shortcut").performClick()
        rule.onNodeWithTag("portal-help-picker").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { signal.value = PortalSignal.TRANSPORT }
        rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
        rule.onNodeWithTag("portal-help-close").performClick()
        assertEquals(0, changes)
        rule.runOnIdle { signal.value = PortalSignal.CERTIFICATE; idle.value = false }
        rule.onNodeWithTag("portal-help-shortcut").performClick()
        rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
        rule.runOnIdle { idle.value = true }
        rule.onNodeWithTag("portal-help-picker").performScrollTo().performClick()
        rule.onNodeWithTag("portal-help").assertDoesNotExist()
        assertEquals(1, changes)
        assertEquals(0, probes)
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
                            PortalToolsWindow(primary.value, epoch.value, generation.value),
                            source = { probes++; null },
                            advice = PortalAdvice(signal.value) { idle.value },
                        ) {
                            Column {
                                PortalToolsMenu { menuDismissals++ }
                                PortalHelpShortcut()
                                PortalHelpSurface { changes++ }
                            }
                        }
                    }
                }
            }
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("portal-help-menu").fetchSemanticsNodes().isNotEmpty() }
            check()
        }
    }
}
