package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave22ClientAuthPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun compactReviewDisclosesSessionBeforeConsentAndResetsDetailsOnNewRequest() {
        RuntimeEnvironment.setFontScale(2f)
        val events = mutableListOf<String>()
        val ready = InteractiveClientAuthPrompt(
            UUID.randomUUID(), "auth.example.invalid", "https://portal.example.invalid",
            "María García", null,
        )
        val prompt = mutableStateOf(ready)
        val resources = RuntimeEnvironment.getApplication().resources
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    InteractiveClientAuthDialog(
                        prompt.value, { events += "confirm" }, { events += "unlock" }, { events += "cancel" },
                    )
                }
            }
        }
        val confirm = rule.onNodeWithTag("interactive-client-auth-confirm")
        val cancel = rule.onNodeWithTag("interactive-client-auth-cancel")
        val unlock = rule.onNodeWithTag("interactive-client-auth-unlock")
        val toggle = rule.onNodeWithTag("interactive-client-auth-details-toggle")
        val details = rule.onNodeWithTag("interactive-client-auth-details", useUnmergedTree = true)
        val longNotice = rule.onNodeWithText(resources.getString(R.string.interactive_tls_cache_notice))
        confirm.assertIsDisplayed().assertIsEnabled()
        cancel.assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithText(resources.getString(R.string.wave22_client_auth_session))
            .performScrollTo().assertIsDisplayed()
        longNotice.assertDoesNotExist()
        details.assertDoesNotExist()
        toggle.performScrollTo().performClick()
        longNotice.performScrollTo().assertIsDisplayed()
        confirm.assertIsDisplayed()
        cancel.assertIsDisplayed()
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }
        confirm.performClick()
        rule.runOnIdle {
            assertEquals(listOf("confirm"), events)
            events.clear()
            prompt.value = ready.copy(
                token = UUID.randomUUID(),
                pageOrigin = "https://auth.example.invalid:8443",
                certificateOwner = null,
                problem = InteractiveClientAuthProblem.NO_CERTIFICATE,
            )
        }
        details.assertDoesNotExist()
        longNotice.assertDoesNotExist()
        confirm.assertDoesNotExist()
        rule.onNodeWithText(resources.getString(R.string.interactive_tls_page, "auth.example.invalid:8443"))
            .assertDoesNotExist()
        unlock.assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf("unlock"), events)
            events.clear()
            prompt.value = prompt.value.copy(
                token = UUID.randomUUID(),
                problem = InteractiveClientAuthProblem.UNSUPPORTED_SERVER_KEY_TYPE,
            )
        }
        unlock.assertIsDisplayed().assertIsNotEnabled()
        cancel.assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf("cancel"), events) }
    }
}
