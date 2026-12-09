package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationContent
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationState
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave17OfflineSignerStatusInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun offlineMixedResultShowsEverySignerStatusBeforeDisclosure() {
        val signatures = listOf(
            OfflineDocumentSignature("Fixture A", "fixture-time-A", true, true),
            OfflineDocumentSignature("Fixture B", "fixture-time-B", false, false),
            OfflineDocumentSignature("Fixture C", null, true, false),
            OfflineDocumentSignature("Fixture D", null, false, true),
        )
        val result = OfflineVerificationState(
            outcome = OfflineVerificationOutcome.INVALID,
            document = OfflineDocumentVerification(signatures, unsignedChanges = true),
            verifiedSigners = 2,
        )
        val state = mutableStateOf(result)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var resources: android.content.res.Resources
            scenario.onActivity { activity ->
                resources = activity.resources
                // No picker, document I/O, verifier invocation or network dependency.
                val controller = OfflineVerificationController(activity.lifecycleScope)
                activity.setContent {
                    MaterialTheme { OfflineVerificationContent(state.value, controller, {}, {}) }
                }
            }
            val collapsed = SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, resources.getString(R.string.wave17_signer_collapsed),
            )
            val expanded = SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, resources.getString(R.string.wave17_signer_expanded),
            )
            signatures.forEachIndexed { index, signature ->
                val labels = buildList {
                    add(resources.getString(R.string.signature_verification_signer, index + 1, signature.signer))
                    add(resources.getString(if (signature.verified) R.string.wave17_signer_local_checked
                        else R.string.wave17_signer_local_not_verified))
                    if (signature.laterChanges) add(resources.getString(R.string.wave17_signer_later_changes))
                }
                row(index + 1).assert(collapsed).assertTextEquals(*labels.toTypedArray())
            }
            rule.onNodeWithText(resources.getString(R.string.signature_verification_scope)).assertExists()
            rule.onNodeWithText(resources.getString(R.string.signature_verification_unsigned_changes)).assertExists()
            rule.onNodeWithText("fixture-time-A", substring = true).assertDoesNotExist()
            row(1).performSemanticsAction(SemanticsActions.OnClick)
            row(1).assert(expanded)
            row(2).assert(collapsed)
            rule.onNodeWithText("fixture-time-A", substring = true).assertExists()
            rule.runOnIdle { state.value = OfflineVerificationState() }
            row(1).assertDoesNotExist()
            rule.runOnIdle { state.value = result }
            row(1).assert(collapsed)
            rule.onNodeWithText("fixture-time-A", substring = true).assertDoesNotExist()
        }
    }

    private fun row(number: Int) = rule.onNodeWithTag("offline-verification-signer-$number")
}
