package dev.junta.firmamobile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.LocalSigningFailure
import dev.junta.firmamobile.ui.localFileSigningDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave19LocalSigningStageInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun busyStagesAndRetryAndSavedActionsAreDistinctWithoutNetwork() {
        val state = mutableStateOf<LocalFileSigningState>(LocalFileSigningState.Loading)
        val pending = mutableStateOf(false)
        val confirms = mutableListOf<LocalFileSigningState>()
        var choices = 0
        var closes = 0
        withWave14Content({
            localFileSigningDialog(state.value, pending.value, { confirms += it }, { choices++ }, { closes++ })
        }) { activity ->
            val choose = rule.onNodeWithText(activity.getString(R.string.local_signing_choose))
            val confirm = rule.onNodeWithTag("local-signing-confirm")
            val cancel = rule.onNodeWithTag("local-signing-cancel")
            val busy = listOf(
                LocalFileSigningState.Loading to R.string.local_signing_loading,
                LocalFileSigningState.Signing to R.string.local_signing_signing,
                LocalFileSigningState.Saving to R.string.local_signing_saving,
            )
            for ((stage, message) in busy) {
                for (pickerPending in listOf(false, true)) {
                    rule.runOnIdle { state.value = stage; pending.value = pickerPending }
                    rule.onNodeWithTag("local-signing-busy-status").performScrollTo().assertIsDisplayed()
                        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                    rule.onNodeWithText(activity.getString(message)).assertIsDisplayed()
                    rule.onNodeWithTag("local-signing-progress").assertExists()
                    choose.assertDoesNotExist()
                    confirm.assertDoesNotExist()
                    cancel.assertIsDisplayed().assertIsEnabled()
                }
            }
            cancel.performClick()
            val ready = LocalFileSigningState.Ready(1, "fixture.pdf", LocalSaveRetry.FAILED)
            rule.runOnIdle { state.value = ready; pending.value = true }
            confirm.assertIsNotEnabled()
            choose.assertDoesNotExist()
            rule.runOnIdle { pending.value = false }
            rule.onNodeWithText(activity.getString(R.string.wave19_local_signature_filename, "fixture.pdf.csig"))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(activity.getString(R.string.local_signing_ready)).performScrollTo().assertIsDisplayed()
            confirm.assertIsEnabled().performClick()
            rule.runOnIdle {
                assertEquals(1, confirms.size)
                assertSame(ready, confirms.single())
                state.value = LocalFileSigningState.Saved(LocalSigningDestination("content://fixture/saved", "actual.csig"))
            }
            rule.onNodeWithText(activity.getString(R.string.local_signing_name, "actual.csig"))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("local-signing-share").assertIsEnabled()
            confirm.assertDoesNotExist()
            choose.performScrollTo().performClick()
            rule.runOnIdle { state.value = LocalFileSigningState.Failed(LocalSigningFailure.SigningFailed) }
            rule.onNodeWithText(activity.getString(R.string.wave16_local_sign_failed)).performScrollTo().assertIsDisplayed()
            choose.performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(2, choices)
                assertEquals(1, closes)
                assertEquals(1, confirms.size)
            }
        }
    }
}
