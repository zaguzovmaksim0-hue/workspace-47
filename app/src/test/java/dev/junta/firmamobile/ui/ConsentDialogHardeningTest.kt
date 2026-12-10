package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w360dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ConsentDialogHardeningTest {
    @get:Rule val rule = createComposeRule()

    @Test fun interactiveClientAuthArmsConfirmAndRearmsOnNewPromptOrUnlock() {
        rule.mainClock.autoAdvance = false
        val firstToken = UUID.randomUUID()
        val prompt = mutableStateOf(
            InteractiveClientAuthPrompt(
                token = firstToken,
                server = "auth.example.invalid",
                pageOrigin = "https://portal.example.invalid",
                certificateOwner = null,
                problem = InteractiveClientAuthProblem.NO_CERTIFICATE,
            ),
        )
        rule.setContent {
            JuntaFirmaTheme {
                InteractiveClientAuthDialog(prompt.value, {}, {}, {})
            }
        }
        publishPausedMutation()
        // Unlock action is not delayed; only certificate confirmation is armed.
        rule.onNodeWithTag("interactive-client-auth-unlock").assertIsEnabled()
        rule.onNodeWithTag("interactive-client-auth-cancel").assertIsEnabled()

        // Transitioning canConfirm false -> true for the same token must start unarmed.
        rule.runOnIdle {
            prompt.value = prompt.value.copy(certificateOwner = "Ana García", problem = null)
        }
        publishPausedMutation()
        assertArmsAfterDelay("interactive-client-auth-confirm")

        // Replacing with a new token must disarm and re-run the delay.
        rule.runOnIdle {
            prompt.value = prompt.value.copy(token = UUID.randomUUID())
        }
        publishPausedMutation()
        assertArmsAfterDelay("interactive-client-auth-confirm")
    }

    @Test fun certificateSelectionDialogRearmsOnDistinctRequestIdentityAndSetsFlagSecure() {
        rule.mainClock.autoAdvance = false
        val requestKey = mutableStateOf<Any>(UUID.randomUUID())
        val host = mutableStateOf("portal-a.example.invalid")
        val owner = mutableStateOf("Ana García")
        val description = mutableStateOf("Selección inicial")
        rule.setContent {
            JuntaFirmaTheme {
                CertificateSelectionConfirmationDialog(
                    host = host.value,
                    certificateOwner = owner.value,
                    safeDescription = description.value,
                    onContinue = {},
                    onCancel = {},
                    requestKey = requestKey.value,
                )
            }
        }
        publishPausedMutation()
        assertLatestDialogSecure("CertificateSelectionConfirmationDialog")
        assertArmsAfterDelay("certificate-selection-confirm")

        // Distinct request with identical display fields must still reset consent arming.
        rule.runOnIdle { requestKey.value = UUID.randomUUID() }
        publishPausedMutation()
        assertArmsAfterDelay("certificate-selection-confirm")

        // Changing host with the same key must also reset consent arming.
        rule.runOnIdle { host.value = "portal-b.example.invalid" }
        publishPausedMutation()
        assertArmsAfterDelay("certificate-selection-confirm")
    }

    @Test fun browserConfirmationDialogsSetFlagSecure() {
        val request = AfirmaRequest(
            rawUri = "afirma://sign?dat=synthetic",
            origin = TrustedOrigin("https", "sede.example.invalid", 443),
            operation = AfirmaOperation.SIGN,
            parameters = emptyMap(),
        )
        val variant = mutableStateOf(0)
        rule.setContent {
            JuntaFirmaTheme {
                when (variant.value) {
                    0 -> ClientAuthConfirmationDialog(
                        organization = "Administración",
                        host = "sede.example.invalid",
                        certificate = ClientAuthConsentIdentity("Ana García", "fingerprint"),
                        actions = ClientAuthDialogActions({}, {}, {}),
                    )
                    else -> AfirmaObservationDialog(request, "Ana García", {}, {})
                }
            }
        }
        rule.runOnIdle { assertLatestDialogSecure("ClientAuthConfirmationDialog") }
        rule.runOnIdle { variant.value = 1 }
        rule.runOnIdle { assertLatestDialogSecure("AfirmaObservationDialog") }
    }

    @Test fun nativeAfirmaSaveDialogHardensConsentAndRecoversFromPickerLaunchFailure() {
        rule.mainClock.autoAdvance = false
        val ledger = SavePickerLedger(mutableStateOf(null))
        val flow = NativeAfirmaSaveFlow(
            scope = CoroutineScope(Dispatchers.Unconfined),
            destination = object : AfirmaSaveDestination {
                override fun displayName(uri: Uri) = "receipt.pdf"
                override fun open(uri: Uri) = ByteArrayOutputStream()
            },
            ledger = ledger,
            awaitForeground = {},
            execution = SaveExecution(now = { 0L }, ioDispatcher = Dispatchers.Unconfined),
            foreground = { true },
        )
        val save = AfirmaSaveInvocation(
            AfirmaSaveDetails.create("https://portal.example.invalid", null, mapOf("filename" to "receipt.pdf")),
            null,
            null,
            byteArrayOf(42),
            AfirmaSaveProtocol.LEGACY,
        )
        assertTrue(flow.offer(save, { true }) { error("No relay") })
        rule.setContent {
            MaterialTheme {
                NativeAfirmaSaveDialog(flow) { throw ActivityNotFoundException("No picker") }
            }
        }
        publishPausedMutation()
        assertLatestDialogSecure("NativeAfirmaSaveDialog")
        val title = RuntimeEnvironment.getApplication().getString(R.string.document_download_title)
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onNode(heading and hasAnyDescendant(hasText(title)), useUnmergedTree = true).assertExists()

        rule.onNodeWithTag("afirma-save-cancel").assertIsEnabled()
        assertArmsAfterDelay("afirma-save-confirm")

        rule.onNodeWithTag("afirma-save-confirm").performClick()
        publishPausedMutation()
        assertEquals(SavePhase.FINISHED, flow.pending?.phase)
        assertEquals(AfirmaSaveOutcome.FAILED, flow.pending?.outcome)
        assertFalse(ledger.busy)
        assertFalse(ledger.outstanding)
        flow.invalidate()
    }

    @Test fun afirmaSavePickerNoticeSetsFlagSecure() {
        val marker = mutableStateOf<String?>("write:${UUID.randomUUID()}")
        val ledger = SavePickerLedger(marker)
        assertTrue(ledger.interrupted)
        rule.setContent {
            MaterialTheme {
                AfirmaSavePickerNotice(ledger)
            }
        }
        rule.runOnIdle { assertLatestDialogSecure("AfirmaSavePickerNotice") }
    }

    private fun publishPausedMutation() {
        // Flush snapshot apply notifications before advancing two frames (~32ms, well below
        // CONSENT_ARM_DELAY_MS) so parent and Dialog subcomposition semantics both reflect
        // the mutation before assertions inspect enabled state.
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun assertArmsAfterDelay(confirmTag: String) {
        val confirm = rule.onNodeWithTag(confirmTag)
        confirm.assertIsNotEnabled()
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS - ARMING_CHECK_MARGIN_MS)
        rule.waitForIdle()
        confirm.assertIsNotEnabled()
        rule.mainClock.advanceTimeBy(ARMING_CHECK_MARGIN_MS + 100L)
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        confirm.assertIsEnabled()
    }

    private fun assertLatestDialogSecure(label: String) {
        val window = checkNotNull(ShadowDialog.getLatestDialog().window)
        assertTrue("$label must set FLAG_SECURE", window.attributes.flags and FLAG_SECURE != 0)
    }

    private companion object {
        const val ARMING_CHECK_MARGIN_MS = 100L
    }
}
