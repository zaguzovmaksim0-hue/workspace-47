package dev.junta.firmamobile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.LocalSigningFailure
import dev.junta.firmamobile.ui.LocalSigningDialogActions
import dev.junta.firmamobile.ui.localFileSigningDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave25LocalSigningRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun recoveryMatrixAtNormalAndDoubleSystemFontScale() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                rule.waitUntil(timeoutMillis = 10_000) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseFailures(scale)
                exerciseRetryAndShare(scale)
                exerciseBusy(scale)
            }
        } finally {
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            rule.waitUntil(timeoutMillis = 10_000) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseFailures(scale: Float) {
        val state = mutableStateOf<LocalFileSigningState>(LocalFileSigningState.Idle)
        val pending = mutableStateOf(false)
        var choices = 0
        var closes = 0
        withWave14Content({
            localFileSigningDialog(
                state.value, pending.value, { error("Unexpected confirm") }, { choices++ }, { closes++ },
            )
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            val messages = mapOf(
                LocalSigningFailure.FileTooLarge to R.string.wave16_local_too_large,
                LocalSigningFailure.ReadFailed to R.string.wave16_local_read_failed,
                LocalSigningFailure.CertificateUnavailable to R.string.wave16_local_certificate_unavailable,
                LocalSigningFailure.SigningFailed to R.string.wave16_local_sign_failed,
                LocalSigningFailure.SaveFailed to R.string.wave25_local_save_restart,
                LocalSigningFailure.Unexpected to R.string.wave25_local_restart,
            )
            val choose = rule.onNodeWithTag("local-signing-choose")
            val close = rule.onNodeWithTag("local-signing-cancel")
            val chooseText = activity.getString(R.string.local_signing_choose)
            for ((reason, message) in messages) {
                rule.runOnIdle { state.value = LocalFileSigningState.Failed(reason); pending.value = false }
                assertReadable(rule.onNodeWithText(activity.getString(message)))
                rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
                rule.onNodeWithTag("local-signing-share").assertDoesNotExist()
                close.assertIsDisplayed().assertIsEnabled()
                val canChoose = reason != LocalSigningFailure.CertificateUnavailable
                rule.onAllNodesWithText(chooseText).assertCountEquals(if (canChoose) 1 else 0)
                if (canChoose) {
                    choose.performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
                } else {
                    choose.assertDoesNotExist()
                    close.performClick()
                }
                rule.runOnIdle { pending.value = true }
                choose.assertDoesNotExist()
                rule.onAllNodesWithText(chooseText).assertCountEquals(0)
            }
            rule.runOnIdle {
                assertEquals(messages.size - 1, choices)
                assertEquals(1, closes)
            }
        }
    }

    private fun exerciseRetryAndShare(scale: Float) {
        val state = mutableStateOf<LocalFileSigningState>(LocalFileSigningState.Idle)
        val pending = mutableStateOf(false)
        val confirmations = mutableListOf<LocalFileSigningState>()
        val shares = mutableListOf<LocalFileSigningState.Saved>()
        var choices = 0
        withWave14Content({
            localFileSigningDialog(state.value, pending.value, LocalSigningDialogActions(
                { confirmations += it }, { choices++ },
                { error("Unexpected close") }, { shares += it; false },
            ))
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            val confirm = rule.onNodeWithTag("local-signing-confirm")
            val choose = rule.onNodeWithTag("local-signing-choose")
            val retries = listOf(LocalSaveRetry.CANCELLED, LocalSaveRetry.FAILED).map {
                LocalFileSigningState.Ready(1, "fixture.pdf", it)
            }
            for (ready in retries) {
                rule.runOnIdle { state.value = ready; pending.value = false }
                rule.onNodeWithText(activity.getString(R.string.local_signing_ready))
                    .performScrollTo().assertIsDisplayed()
                assertReadable(rule.onNodeWithText(activity.getString(R.string.wave25_local_retry_ready)))
                rule.onNodeWithText(activity.getString(R.string.wave19_local_signature_filename, "fixture.pdf.csig"))
                    .performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(activity.getString(R.string.local_signing_saved)).assertDoesNotExist()
                rule.onAllNodesWithText(activity.getString(R.string.ux_w11_02_save_again)).assertCountEquals(1)
                rule.runOnIdle { pending.value = true }
                confirm.assertIsNotEnabled()
                choose.assertDoesNotExist()
                rule.runOnIdle { pending.value = false }
                confirm.assertIsDisplayed().assertIsEnabled().performClick()
            }
            val destination = LocalSigningDestination("content://fixture/saved", "fixture.pdf.csig")
            val saved = LocalFileSigningState.Saved(destination)
            rule.runOnIdle { state.value = saved }
            confirm.assertDoesNotExist()
            rule.onNodeWithText(activity.getString(R.string.local_signing_saved)).performScrollTo().assertIsDisplayed()
            rule.onAllNodesWithText(activity.getString(R.string.ux_w11_02_share)).assertCountEquals(1)
            rule.onNodeWithTag("local-signing-share").assertIsDisplayed().assertIsEnabled().performClick()
            assertReadable(rule.onNodeWithText(activity.getString(R.string.ux_w11_02_share_failed)))
            rule.onNodeWithText(activity.getString(R.string.local_signing_name, destination.name))
                .performScrollTo().assertIsDisplayed()
            choose.performScrollTo().assertIsDisplayed().performClick()
            rule.runOnIdle {
                assertEquals(2, confirmations.size)
                retries.zip(confirmations).forEach { (expected, actual) -> assertSame(expected, actual) }
                assertEquals(1, shares.size)
                assertSame(saved, shares.single())
                assertEquals(destination, saved.destination)
                assertEquals(1, choices)
            }
        }
    }

    private fun exerciseBusy(scale: Float) {
        val state = mutableStateOf<LocalFileSigningState>(LocalFileSigningState.Loading)
        val pending = mutableStateOf(false)
        var closes = 0
        withWave14Content({
            localFileSigningDialog(state.value, pending.value, LocalSigningDialogActions(
                { error("Unexpected confirm") }, { error("Unexpected choose") },
                { closes++ }, { error("Unexpected share") },
            ))
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            val stages = listOf(
                LocalFileSigningState.Loading, LocalFileSigningState.Signing, LocalFileSigningState.Saving,
            )
            for (stage in stages) {
                for (pickerPending in listOf(false, true)) {
                    rule.runOnIdle { state.value = stage; pending.value = pickerPending }
                    rule.onNodeWithTag("local-signing-busy-status").performScrollTo().assertIsDisplayed()
                    rule.onNodeWithTag("local-signing-progress").assertExists()
                    rule.onNodeWithTag("local-signing-choose").assertDoesNotExist()
                    rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
                    rule.onNodeWithTag("local-signing-share").assertDoesNotExist()
                    rule.onNodeWithTag("local-signing-cancel").assertIsDisplayed().assertIsEnabled()
                }
            }
            rule.onNodeWithTag("local-signing-cancel").performClick()
            rule.runOnIdle { assertEquals(1, closes) }
        }
    }

    private fun assertReadable(node: SemanticsNodeInteraction) {
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
    }

    private fun shell(command: String): String =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }
}
