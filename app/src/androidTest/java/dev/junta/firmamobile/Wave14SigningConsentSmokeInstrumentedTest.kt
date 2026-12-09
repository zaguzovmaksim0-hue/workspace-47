package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeBatchConsentReview
import dev.junta.firmamobile.afirma.servlet.NativeBatchDescriptor
import dev.junta.firmamobile.afirma.servlet.NativeBatchItem
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.BatchSigningDocumentReview
import dev.junta.firmamobile.signing.BatchSigningFormat
import dev.junta.firmamobile.signing.NormalizedBatchSigningDocument
import dev.junta.firmamobile.signing.SigningAlgorithm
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

/** Exercise the production consent surfaces without a WebView, signing key, file or network. */
@RunWith(AndroidJUnit4::class)
class Wave14SigningConsentSmokeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun ordinaryReviewBelongsToTheRequestAndOnlyAnExplicitTapSigns() {
        val first = UUID(0, 1)
        val second = UUID(0, 2)
        val pending = mutableStateOf(ordinary(first, listOf("annex-a", "annex-b")))
        val decisions = mutableListOf<Pair<String, UUID>>()
        withWave14Content({
            val request = pending.value
            SigningConfirmationDialog(
                state = request,
                onConfirm = { decisions += "confirm" to request.requestId },
                onCancel = { decisions += "cancel" to request.requestId },
            )
        }) {
            rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
            toggle("signing-batch-documents-toggle")
            listOf("annex-a", "annex-b").forEachIndexed { index, label ->
                rule.onNodeWithTag("signing-batch-document-$index").performScrollTo()
                    .assertIsDisplayed().assertTextContains(label, substring = true)
            }
            assertActions("signing-confirmation-confirm", "signing-confirmation-cancel")
            rule.runOnIdle {
                assertEquals(emptyList<Pair<String, UUID>>(), decisions)
                pending.value = ordinary(second, listOf("replacement"))
            }
            rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
            toggle("signing-batch-documents-toggle")
            rule.onNodeWithTag("signing-batch-document-0").assertTextContains("replacement", substring = true)
            rule.onNodeWithTag("signing-batch-document-1").assertDoesNotExist()
            toggle("signing-batch-documents-toggle")
            rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
            assertActions("signing-confirmation-confirm", "signing-confirmation-cancel")
            rule.onNodeWithTag("signing-confirmation-confirm").performClick()
            rule.runOnIdle { assertEquals(listOf("confirm" to second), decisions) }
        }
    }

    @Test
    fun nativeDetailsAndDocumentsResetTogetherOnANewTokenWithoutAnyConsent() {
        val first = UUID(1, 1)
        val second = UUID(1, 2)
        val prompt = mutableStateOf(native(first))
        val decisions = mutableListOf<Pair<String, UUID>>()
        withWave14Content({
            val current = prompt.value
            NativeAfirmaConsentDialog(
                current, onConfirm = { decisions += "confirm" to current.token },
                onUnlock = { decisions += "unlock" to current.token },
                onCancel = { decisions += "cancel" to current.token },
                onDismiss = { decisions += "dismiss" to current.token },
            )
        }) {
            // Both independently keyed disclosures must close even if only the token changes.
            val panels = listOf("native-batch-documents", "native-afirma-details")
            panels.forEach { tag ->
                rule.onNodeWithTag(tag).assertDoesNotExist()
                toggle("$tag-toggle")
                rule.onNodeWithTag(tag).assertExists()
            }
            rule.onNodeWithTag("native-batch-document-0").assertTextContains("notice", substring = true)
            assertActions("native-afirma-confirm", "native-afirma-cancel")
            rule.runOnIdle {
                assertEquals(emptyList<Pair<String, UUID>>(), decisions)
                prompt.value = prompt.value.copy(token = second)
            }
            panels.forEach { rule.onNodeWithTag(it).assertDoesNotExist() }
            assertActions("native-afirma-confirm", "native-afirma-cancel")
            rule.onNodeWithTag("native-afirma-cancel").performClick()
            rule.runOnIdle { assertEquals(listOf("cancel" to second), decisions) }
        }
    }

    private fun toggle(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun assertActions(confirm: String, cancel: String) {
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS)
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onNodeWithTag(confirm).assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag(cancel).assertIsDisplayed().assertIsEnabled()
    }

    private fun ordinary(id: UUID, labels: List<String>) = SigningUiState.AwaitingConfirmation(
        requestId = id, siteHost = "portal.example", profileName = "Portal",
        compatibilityStatus = CompatibilityStatus.VERIFIED_E2E, safeDescription = "Trámite",
        format = "CAdES", algorithm = "SHA256withRSA", certificateOwner = "Demo",
        requiresLegacySha1Warning = false,
        batchDocumentReview = BatchSigningDocumentReview(labels.map {
            NormalizedBatchSigningDocument(it, "fixture", BatchSigningFormat.CADES)
        }),
    )

    private fun native(token: UUID): AfirmaConsentPrompt {
        val descriptor = NativeBatchDescriptor(
            true, SigningAlgorithm.SHA256_WITH_RSA, false,
            listOf(NativeBatchItem("notice", "CAdES", "sign", "fixture", emptyMap())),
        )
        return AfirmaConsentPrompt(
            token = token, phase = AfirmaConsentPhase.REVIEW, certificateOwner = "Demo", problem = null,
            details = AfirmaConsentDetails(
                sourceOrigin = "https://portal.example", destination = "https://service.example",
                operation = "batch", format = "Batch", algorithm = "SHA256withRSA",
                payloadBytes = 7, payloadSha256 = null, batchItems = descriptor.items.size,
                delegatedSigning = true, batchReview = NativeBatchConsentReview.from(descriptor, localBatch = false),
            ),
        )
    }
}

/** The test manifest supplies a plain Activity; no production Activity, navigation or storage is started. */
internal fun withWave14Content(content: @Composable () -> Unit, test: (ComponentActivity) -> Unit) {
    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
        lateinit var activity: ComponentActivity
        scenario.onActivity {
            activity = it
            it.setContent { JuntaFirmaTheme { content() } }
        }
        test(activity)
    }
}
