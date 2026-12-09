package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.ui.NativeAfirmaConsentDialog
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeBatchFinishedDialogInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun thirtyTwoResultsRemainScrollableWithoutTurningUncertainDeliveryIntoSuccess() {
        val receipt = NativeBatchReceipt(NativeBatchReceipt.Origin.SERVICE, (1..32).map {
            NativeBatchReceipt.Entry("Document $it", if (it == 32) "ERROR_POST" else "DONE_AND_SAVED", if (it == 32) "Synthetic service failure" else null)
        })
        var closed = 0; var signed = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity { a ->
                activity = a
                a.setContent {
                    NativeAfirmaConsentDialog(prompt(receipt, AfirmaConsentPhase.FINISHED, AfirmaConsentProblem.UNCERTAIN),
                        onConfirm = { signed++ }, onUnlock = { error("No unlock for completed results") },
                        onCancel = { error("No cancellation upload from result view") }, onDismiss = { closed++ })
                }
            }
            rule.onNodeWithTag("native-batch-details-toggle").performScrollTo().performClick()
            rule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
            rule.onNodeWithTag("native-batch-result-0").assertDoesNotExist()
            rule.onNodeWithTag("native-batch-result-31").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(activity.getString(R.string.native_batch_id, 32, "Document 32")).assertIsDisplayed()
            rule.onNodeWithTag("native-batch-technical-31").performScrollTo().performClick()
            rule.onNodeWithText(activity.getString(R.string.native_batch_status, "ERROR_POST"))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-filter-all").performScrollTo().performClick().assertIsSelected()
            assertPageSize(8, 32)
            repeat(3) { page ->
                rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
                assertPageSize((page + 2) * 8, 32)
            }
            rule.onNodeWithTag("native-batch-result-0").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-result-31").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()
            rule.onNodeWithText(activity.getString(R.string.native_afirma_uncertain)).assertExists()
            rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-unlock").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-cancel").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-close").performClick()
            rule.runOnIdle { assertEquals(1, closed); assertEquals(0, signed) }
        }
    }

    @Test fun replacingReceiptResetsExpandedPageToEightRows() {
        val original = NativeBatchReceipt(NativeBatchReceipt.Origin.SERVICE, (1..16).map {
            NativeBatchReceipt.Entry("Original $it", "DONE_AND_SAVED", null)
        })
        val replacement = NativeBatchReceipt(NativeBatchReceipt.Origin.SERVICE, (1..16).map {
            NativeBatchReceipt.Entry("Replacement $it", "DONE_AND_SAVED", null)
        })
        val current = mutableStateOf(prompt(original, AfirmaConsentPhase.FINISHED, AfirmaConsentProblem.UNCERTAIN))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity { a ->
                activity = a
                a.setContent {
                    NativeAfirmaConsentDialog(current.value,
                        onConfirm = { error("No second signature") }, onUnlock = {}, onCancel = {}, onDismiss = {})
                }
            }
            val toggle = rule.onNodeWithTag("native-batch-details-toggle")
            toggle.performScrollTo().performClick()
            rule.onNodeWithTag("native-batch-filter-all").assertIsSelected()
            assertPageSize(8, 16)
            rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
            assertPageSize(16, 16)
            rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()

            rule.runOnIdle { current.value = current.value.copy(batchReceipt = replacement) }

            rule.onNodeWithTag("native-batch-details").assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.onNodeWithTag("native-batch-filter-all").assertIsSelected()
            assertPageSize(8, 16)
            rule.onNodeWithText(activity.getString(R.string.native_batch_id, 1, "Original 1")).assertDoesNotExist()
            rule.onNodeWithText(activity.getString(R.string.native_batch_id, 1, "Replacement 1"))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-show-more").performScrollTo().assertIsDisplayed()
        }
    }

    private fun assertPageSize(visible: Int, total: Int) {
        repeat(total) { index ->
            val row = rule.onNodeWithTag("native-batch-result-$index")
            if (index < visible) row.assertExists() else row.assertDoesNotExist()
        }
    }

    @Test fun anInProgressOperationDoesNotPublishATerminalResultView() {
        val receipt = NativeBatchReceipt(NativeBatchReceipt.Origin.LOCAL,
            listOf(NativeBatchReceipt.Entry("Document 1", "DONE_AND_SAVED", null)))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    NativeAfirmaConsentDialog(prompt(receipt, AfirmaConsentPhase.SENDING, null),
                        onConfirm = { error("No second signature") }, onUnlock = {}, onCancel = {}, onDismiss = {})
                }
            }
            rule.onNodeWithTag("native-batch-details-toggle").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed()
        }
    }

    private fun prompt(receipt: NativeBatchReceipt, phase: AfirmaConsentPhase, problem: AfirmaConsentProblem?) = AfirmaConsentPrompt(
        token = UUID.randomUUID(),
        details = AfirmaConsentDetails("https://source.example", "https://storage.example/put", "batch", "Batch", "SHA256withRSA", 42,
            "00".repeat(32), batchItems = receipt.entries.size, delegatedSigning = true),
        phase = phase, certificateOwner = "Synthetic test identity", problem = problem, batchReceipt = receipt,
    )
}
