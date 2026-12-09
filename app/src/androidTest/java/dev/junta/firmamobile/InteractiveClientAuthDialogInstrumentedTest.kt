package dev.junta.firmamobile

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.ui.InteractiveClientAuthDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI-only synthetic prompts. No TLS server, real certificate or account is used. */
@RunWith(AndroidJUnit4::class)
class InteractiveClientAuthDialogInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun lockedPromptOffersUnlockWithoutInvokingCertificateConfirmation() {
        var unlocked = 0; var confirmed = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    InteractiveClientAuthDialog(
                        prompt = prompt(null, InteractiveClientAuthProblem.NO_CERTIFICATE),
                        onConfirm = { confirmed++ }, onUnlock = { unlocked++ }, onCancel = {},
                    )
                }
            }
            rule.onNodeWithTag("interactive-client-auth-unlock").assertIsDisplayed().performClick()
            rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
            rule.runOnIdle { assertEquals(1, unlocked); assertEquals(0, confirmed) }
        }
    }

    @Test fun readyPromptSeparatesTheRequestingServerFromTheOpenPage() {
        var confirmed = 0; var unlocked = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var activityContext: android.content.Context? = null
            scenario.onActivity { activityContext = it }
            val strings = checkNotNull(activityContext).resources
            scenario.onActivity { activity ->
                activity.setContent {
                    InteractiveClientAuthDialog(
                        prompt = prompt("Persona de prueba", null),
                        onConfirm = { confirmed++ }, onUnlock = { unlocked++ }, onCancel = {},
                    )
                }
            }
            rule.onNodeWithText(strings.getString(R.string.interactive_tls_server, "auth.synthetic.example")).assertIsDisplayed()
            rule.onNodeWithText(strings.getString(R.string.interactive_tls_page, "portal.synthetic.example")).performScrollTo().assertIsDisplayed()
            val fullPage = strings.getString(R.string.interactive_tls_page, "https://portal.synthetic.example")
            rule.onNodeWithText(fullPage).assertDoesNotExist()
            rule.onNodeWithTag("interactive-client-auth-details-toggle").performScrollTo().performClick()
            rule.onNodeWithText(fullPage).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("interactive-client-auth-confirm").assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(1, confirmed); assertEquals(0, unlocked) }
        }
    }

    @Test fun incompatibleCertificateCannotBeSentAndCancelIsExplicit() {
        var confirmed = 0; var canceled = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    InteractiveClientAuthDialog(
                        prompt = prompt("Persona de prueba", InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE),
                        onConfirm = { confirmed++ }, onUnlock = {}, onCancel = { canceled++ },
                    )
                }
            }
            rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
            rule.onNodeWithTag("interactive-client-auth-cancel").performClick()
            rule.runOnIdle { assertEquals(0, confirmed); assertEquals(1, canceled) }
        }
    }

    @Test fun allStatesAtNormalFontScale() = exerciseMatrix(1f)

    @Test fun allStatesAtDoubleFontScale() = exerciseMatrix(2f)

    private fun exerciseMatrix(fontScale: Float) {
        val cases = listOf(
            null,
            InteractiveClientAuthProblem.NO_CERTIFICATE,
            InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE,
            InteractiveClientAuthProblem.UNSUPPORTED_SERVER_KEY_TYPE,
        )
        val events = mutableListOf<String>()
        val current = mutableStateOf(prompt("Persona de prueba", null))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: android.content.res.Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                activity.setContent {
                    val configuration = Configuration(LocalConfiguration.current).apply {
                        screenWidthDp = 320
                        screenHeightDp = 640
                        this.fontScale = fontScale
                    }
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    ) {
                        JuntaFirmaTheme {
                            InteractiveClientAuthDialog(
                                current.value,
                                onConfirm = { events += "confirm" },
                                onUnlock = { events += "unlock" },
                                onCancel = { events += "cancel" },
                            )
                        }
                    }
                }
            }
            for (problem in cases) {
                for (page in listOf(
                    "https://auth.synthetic.example",
                    "https://auth.synthetic.example:8443",
                    "https://portal.synthetic.example:8443",
                )) {
                    val owner = if (problem == null ||
                        problem == InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE
                    ) "Persona de prueba" else null
                    val sample = prompt(owner, problem).copy(pageOrigin = page)
                    rule.runOnIdle {
                        current.value = sample
                        events.clear()
                    }
                    val cancel = rule.onNodeWithTag("interactive-client-auth-cancel")
                    cancel.assertIsDisplayed().assertIsEnabled()
                    val action = rule.onNodeWithTag(if (sample.canConfirm) {
                        "interactive-client-auth-confirm"
                    } else {
                        "interactive-client-auth-unlock"
                    })
                    action.assertIsDisplayed()
                    if (sample.canChooseCertificate) action.assertIsEnabled() else action.assertIsNotEnabled()
                    if (!sample.canConfirm) {
                        rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
                    }
                    rule.onNodeWithText(strings.getString(R.string.interactive_tls_server, sample.server))
                        .performScrollTo().assertIsDisplayed()
                    val pageLabel = strings.getString(R.string.interactive_tls_page, page.removePrefix("https://"))
                    if (page.contains("portal.synthetic")) {
                        rule.onNodeWithText(pageLabel).performScrollTo().assertIsDisplayed()
                    } else {
                        rule.onNodeWithText(pageLabel).assertDoesNotExist()
                    }
                    val fullPage = strings.getString(R.string.interactive_tls_page, page)
                    val longCache = strings.getString(R.string.interactive_tls_cache_notice)
                    val shortCache = rule.onNodeWithText(strings.getString(R.string.wave22_client_auth_session))
                    if (sample.canConfirm) shortCache.performScrollTo().assertIsDisplayed()
                    else shortCache.assertDoesNotExist()
                    val problemMessages = mapOf(
                        InteractiveClientAuthProblem.NO_CERTIFICATE to R.string.interactive_tls_unlock_copy,
                        InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE to R.string.interactive_tls_incompatible,
                        InteractiveClientAuthProblem.UNSUPPORTED_SERVER_KEY_TYPE to R.string.interactive_tls_unsupported_server,
                    )
                    for ((state, message) in problemMessages) {
                        val node = rule.onNodeWithText(strings.getString(message))
                        if (problem == state) node.performScrollTo().assertIsDisplayed() else node.assertDoesNotExist()
                    }
                    rule.onNodeWithText(fullPage).assertDoesNotExist()
                    rule.onNodeWithText(longCache).assertDoesNotExist()
                    val toggle = rule.onNodeWithTag("interactive-client-auth-details-toggle")
                    toggle.performScrollTo().assertIsDisplayed().performClick()
                    rule.onNodeWithText(fullPage).performScrollTo().assertIsDisplayed()
                    rule.onNodeWithText(longCache).performScrollTo().assertIsDisplayed()
                    cancel.assertIsDisplayed()
                    action.assertIsDisplayed()
                    toggle.performScrollTo().performClick()
                    rule.onNodeWithText(longCache).assertDoesNotExist()
                    rule.runOnIdle { assertEquals(emptyList<String>(), events) }
                    if (sample.canChooseCertificate) {
                        action.performClick()
                        rule.runOnIdle {
                            assertEquals(listOf(if (sample.canConfirm) "confirm" else "unlock"), events)
                            events.clear()
                        }
                    }
                    val change = rule.onNodeWithTag("interactive-client-auth-change")
                    if (sample.canConfirm) {
                        change.performScrollTo().assertIsDisplayed().performClick()
                        rule.runOnIdle { assertEquals(listOf("unlock"), events); events.clear() }
                    } else {
                        change.assertDoesNotExist()
                    }
                    cancel.assertIsDisplayed().performClick()
                    rule.runOnIdle { assertEquals(listOf("cancel"), events) }
                }
            }
        }
    }

    private fun prompt(owner: String?, problem: InteractiveClientAuthProblem?) = InteractiveClientAuthPrompt(
        UUID.randomUUID(), "auth.synthetic.example", "https://portal.synthetic.example", owner, problem,
    )
}
