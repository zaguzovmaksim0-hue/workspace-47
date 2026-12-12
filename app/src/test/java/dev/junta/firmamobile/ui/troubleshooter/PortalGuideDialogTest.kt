package dev.junta.firmamobile.ui.troubleshooter

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.ui.expat.rememberPortalCopy
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
class PortalGuideDialogTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val state = PortalGuideState().apply { show() }
    private val hint = mutableStateOf(PortalSignal.NONE)
    private val idle = mutableStateOf(true)
    private var pickerCalls = 0

    @Test
    fun fiveProblemsStayAdvisoryUntilAValidExplicitPickerTap() = show {
        for (problem in PortalProblem.entries - PortalProblem.CERTIFICATE) {
            rule.onNodeWithTag("portal-help-" + problem.name).performScrollTo().performClick()
            rule.onNodeWithTag("portal-help-second").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
            if (problem == PortalProblem.SIGNED) {
                rule.onNodeWithText("No acredita la presentación", substring = true).assertExists()
            }
            rule.onNodeWithTag("portal-help-restart").performClick()
        }
        assertEquals(0, pickerCalls)
        rule.onNodeWithTag("portal-help-CERTIFICATE").performScrollTo().performClick()
        rule.runOnIdle { idle.value = false }
        rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
        rule.runOnIdle { idle.value = true }
        rule.onNodeWithTag("portal-help-picker").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("portal-help").assertDoesNotExist()
        assertEquals(1, pickerCalls)
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w640dp-h320dp-land-mdpi")
    fun aSecureConnectionFailureNeverOffersAClientCertificateOverride() {
        state.show(PortalProblem.CERTIFICATE)
        hint.value = PortalSignal.TRANSPORT
        show(scale = 1.8f) {
            rule.onNodeWithText("Stop and", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("portal-help-picker").assertDoesNotExist()
            rule.onNodeWithTag("portal-help-close").assertIsDisplayed().performClick()
            assertEquals(0, pickerCalls)
        }
    }

    private fun show(scale: Float = 1f, check: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(component)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
                        val copy = rememberPortalCopy()
                        val density = Density(LocalDensity.current.density, scale)
                        CompositionLocalProvider(LocalDensity provides density) {
                            if (copy != null) {
                                PortalGuideDialog(copy, state, { PortalAdvice(hint.value) { idle.value } }) {
                                    pickerCalls++
                                }
                            }
                        }
                    }
                }
            }
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("portal-help").fetchSemanticsNodes().isNotEmpty() }
            check()
        }
    }
}
