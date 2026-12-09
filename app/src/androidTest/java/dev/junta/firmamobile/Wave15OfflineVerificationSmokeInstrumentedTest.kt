package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real dialog and controller. Only the document picker and the crypto result are synthetic. */
@RunWith(AndroidJUnit4::class)
class Wave15OfflineVerificationSmokeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun selectionAloneNeverPublishesAVerdictAndCloseDismissesTheDialog() {
        val fixture = OfflineFixture()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                fixture.mount(activity)
            }
            node("verify").assertIsNotEnabled()
            node("result").assertDoesNotExist()
            checkDetails(strings)
            val steps = listOf(
                "pick-cms" to R.string.offline_verification_detached_required,
                "pick-original" to R.string.offline_verification_verified,
                "pick-original" to R.string.signature_verification_invalid,
            )
            for ((picker, verdict) in steps) {
                activate(picker)
                node("result").assertDoesNotExist()
                activate("verify")
                node("result").assertTextEquals(strings.getString(verdict))
            }
            activate("close")
            node("dialog").assertDoesNotExist()
            assertEquals(steps.size, fixture.verifications)
            assertEquals(1, fixture.dismissals)
        }
    }

    private fun checkDetails(strings: Resources) {
        val limits = rule.onNodeWithText(strings.getString(R.string.signature_verification_limits))
        limits.assertDoesNotExist()
        activate("details")
        limits.assertExists()
        activate("details")
        limits.assertDoesNotExist()
    }

    private fun node(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")
    private fun activate(suffix: String) = node(suffix).performSemanticsAction(SemanticsActions.OnClick)
}

private class OfflineFixture {
    var verifications = 0
        private set
    var dismissals = 0
        private set

    fun mount(activity: ComponentActivity) {
        val signature = MemoryDocument("fixture-A")
        val originals = listOf(signature, MemoryDocument("fixture-B")).iterator()
        // The fake verifier compares a few in-memory bytes. Keeping it on Main makes each
        // explicit click deterministic without polling or a real provider/crypto transaction.
        val controller = OfflineVerificationController(
            activity.lifecycleScope, workerDispatcher = Dispatchers.Main.immediate, verifyCms = ::verify,
        )
        val visible = mutableStateOf(true)
        activity.setContent {
            MaterialTheme {
                if (visible.value) OfflineVerificationDialog(
                    controller = controller,
                    onPickCms = { controller.choose(OfflineInputKind.CMS, signature) },
                    onPickOriginal = { controller.choose(OfflineInputKind.ORIGINAL, originals.next()) },
                    onDismiss = { dismissals++; visible.value = false },
                )
            }
        }
    }

    private fun verify(signature: ByteArray, original: ByteArray?): OfflineCmsResult {
        verifications++
        return when {
            original == null -> OfflineCmsResult(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED)
            signature.contentEquals(original) -> OfflineCmsResult(OfflineCmsStatus.VERIFIED, verifiedSigners = 1)
            else -> OfflineCmsResult(OfflineCmsStatus.INVALID)
        }
    }

    private fun OfflineVerificationController.choose(kind: OfflineInputKind, document: MemoryDocument) {
        completeSelection(checkNotNull(beginSelection(kind)), document)
    }

    private class MemoryDocument(label: String) : OfflineDocumentSource {
        private val bytes = label.encodeToByteArray()
        override fun declaredSize() = bytes.size.toLong()
        override fun open() = OfflineOpenedDocument(declaredSize(), bytes.inputStream())
    }
}
