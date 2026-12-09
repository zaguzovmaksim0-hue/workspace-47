package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.DocumentConsentEvidence
import dev.junta.firmamobile.signing.NormalizedSignRequest
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SigningContext
import dev.junta.firmamobile.signing.SigningFormat
import dev.junta.firmamobile.signing.SigningProtocolId
import java.time.Instant
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.CONSENT_ARM_DELAY_MS
import dev.junta.firmamobile.ui.NativeAfirmaConsentDialog
import dev.junta.firmamobile.ui.SigningConfirmationDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SigningDialogDetailsInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun ordinaryDetailsToggleAndResetWithoutConsenting() {
        val evidence = ordinaryEvidence()
        try {
            val digest = checkNotNull(evidence.actualDocument?.sha256ForDisplay())
            val state = mutableStateOf(SigningUiState.AwaitingConfirmation(
                UUID(0, 1), HOST, "Synthetic portal", CompatibilityStatus.VERIFIED_E2E,
                "Synthetic operation", "CAdES", ALGORITHM, OWNER, false, documentConsent = evidence,
            ))
            val events = mutableListOf<String>()
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.setContent {
                    JuntaFirmaTheme {
                        SigningConfirmationDialog(state.value, { events += "confirm" }, { events += "cancel" })
                    }
                } }
                rule.onNodeWithText(HOST, substring = true).performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(OWNER, substring = true).performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("signing-confirmation-confirm").assertIsDisplayed()
                rule.onNodeWithTag("signing-document-sha256").assertDoesNotExist()
                rule.onNodeWithText(ALGORITHM, substring = true).assertDoesNotExist()
                exerciseDetails("signing-technical-details", digest)
                rule.onNodeWithTag("signing-document-sha256").performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(ALGORITHM, substring = true).performScrollTo().assertIsDisplayed()
                rule.runOnIdle { state.value = state.value.copy(requestId = UUID(0, 2)) }
                rule.onNodeWithTag("signing-technical-details").assertDoesNotExist()
                rule.onNodeWithText(ALGORITHM, substring = true).assertDoesNotExist()
                rule.runOnIdle { assertEquals(emptyList<String>(), events) }
                clickConfirm("signing-confirmation-confirm")
                rule.runOnIdle { assertEquals(listOf("confirm"), events) }
                rule.onNodeWithTag("signing-confirmation-cancel").performClick()
                rule.runOnIdle { assertEquals(listOf("confirm", "cancel"), events) }
            }
        } finally { evidence.close() }
    }

    private fun ordinaryEvidence(): DocumentConsentEvidence {
        val document = "synthetic document".encodeToByteArray()
        val envelope = document.copyOf()
        val request = NormalizedSignRequest(
            requestId = UUID(0, 1),
            protocolId = SigningProtocolId("synthetic-document-v1"),
            context = SigningContext(
                profileId = "synthetic-document",
                profileVersion = 1,
                origin = TrustedOrigin("https", HOST, 443),
                navigationId = NavigationId("synthetic-navigation"),
                observedAt = Instant.EPOCH,
                pageUrl = "https://$HOST/sign",
            ),
            algorithm = SigningAlgorithm.SHA256_WITH_RSA,
            format = SigningFormat.PADES,
            safeDescription = "Synthetic operation",
            payload = envelope,
            observedAtMonotonicNanos = 1_000L,
        )
        return request.use { DocumentConsentEvidence.fromEnvelope(it, envelope, document) }
    }

    @Test fun nativeDetailsHideEndpointAndHashAndResetOnTokenChange() {
        val digest = "a".repeat(64)
        val destination = "https://store.example.invalid/storage"
        val state = mutableStateOf(AfirmaConsentPrompt(
            UUID(0, 1), AfirmaConsentDetails("https://$HOST", destination, "sign",
                "CAdES detached", ALGORITHM, 12, digest),
            AfirmaConsentPhase.REVIEW, OWNER, null,
        ))
        val events = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                JuntaFirmaTheme {
                    NativeAfirmaConsentDialog(state.value, { events += "confirm" },
                        { events += "unlock" }, { events += "cancel" }, { events += "dismiss" })
                }
            } }
            rule.onNodeWithText("store.example.invalid").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(OWNER).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-afirma-confirm").assertIsDisplayed()
            rule.onNodeWithText(destination).assertDoesNotExist()
            exerciseDetails("native-afirma-details", digest)
            rule.onNodeWithText(destination).performScrollTo().assertIsDisplayed()
            rule.runOnIdle { state.value = state.value.copy(token = UUID(0, 2)) }
            rule.onNodeWithTag("native-afirma-details").assertDoesNotExist()
            rule.onNodeWithText(destination).assertDoesNotExist()
            rule.onNodeWithText(digest, substring = true).assertDoesNotExist()
            rule.runOnIdle { assertEquals(emptyList<String>(), events) }
            rule.onNodeWithTag("native-afirma-cancel").performClick()
            rule.runOnIdle { assertEquals(listOf("cancel"), events) }
            clickConfirm("native-afirma-confirm")
            rule.runOnIdle { assertEquals(listOf("cancel", "confirm"), events) }
        }
    }

    private fun exerciseDetails(tag: String, technicalText: String) {
        val toggle = rule.onNodeWithTag("$tag-toggle")
        val details = rule.onNodeWithTag(tag)
        val technical = rule.onNodeWithText(technicalText, substring = true)
        details.assertDoesNotExist()
        technical.assertDoesNotExist()
        toggle.performScrollTo().performClick()
        details.assertExists()
        technical.performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().performClick()
        details.assertDoesNotExist()
        technical.assertDoesNotExist()
        toggle.performScrollTo().performClick()
        details.assertExists()
    }

    private fun clickConfirm(tag: String) {
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 100)
        rule.waitForIdle()
        rule.onNodeWithTag(tag).assertIsEnabled().performClick()
    }

    private companion object {
        const val HOST = "portal.example.invalid"
        const val OWNER = "Synthetic Owner"
        const val ALGORITHM = "SHA256withRSA"
    }
}
