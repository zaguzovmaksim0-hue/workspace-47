package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeBatchConsentReview
import dev.junta.firmamobile.afirma.servlet.NativeBatchDescriptor
import dev.junta.firmamobile.afirma.servlet.NativeBatchItem
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.ui.CONSENT_ARM_DELAY_MS
import dev.junta.firmamobile.ui.NativeAfirmaConsentDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic review on API 36. No portal, network, certificate or real signing operation. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave22BatchReviewInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun largeTextKeepsPagingAndExplicitDecisionsIndependent() {
        val current = mutableStateOf(prompt(1))
        val actions = mutableListOf<Pair<String, UUID>>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(LocalDensity.current.density, fontScale = 2.0f),
                    ) {
                        JuntaFirmaTheme {
                            val request = current.value
                            NativeAfirmaConsentDialog(request,
                                { actions += "confirm" to request.token }, {},
                                { actions += "cancel" to request.token }, {})
                        }
                    }
                }
            }
            for (size in listOf(1, 2, 32)) {
                val request = prompt(size)
                rule.runOnIdle { current.value = request }
                rule.onNodeWithTag("native-batch-documents").assertDoesNotExist()
                rule.onNodeWithTag("native-batch-count").performScrollTo()
                    .assertTextEquals(activity.getString(R.string.native_multiphase_count, size))
                assertActions()
                if (size == 1) rule.onNodeWithTag("native-afirma-confirm").performClick()
                click("native-batch-documents-toggle")
                rule.onNodeWithTag("native-batch-document-0").performScrollTo()
                    .assertTextEquals(activity.getString(R.string.signing_batch_document_number, 1))
                rule.onNodeWithTag("native-batch-document-unavailable-0").performScrollTo().assertIsDisplayed()
                val initial = minOf(8, size)
                assertCount(activity, initial, size)
                if (size > 8) {
                    for (shown in 8 until size step 8) {
                        rule.onNodeWithTag("native-batch-document-$shown").assertDoesNotExist()
                        click("native-batch-documents-more")
                        assertCount(activity, minOf(shown + 8, size), size)
                    }
                    rule.onNodeWithTag("native-batch-document-31").performScrollTo()
                        .assertTextEquals(activity.getString(R.string.signing_batch_document_identifier, 32, "fixture-31"))
                    rule.onNodeWithTag("native-batch-document-unavailable-31").performScrollTo().assertIsDisplayed()
                }
                rule.onNodeWithTag("native-batch-documents-more").assertDoesNotExist()
                assertActions()
                if (size == 2) rule.onNodeWithTag("native-afirma-cancel").performClick()
            }
            val large = current.value
            rule.runOnIdle {
                assertEquals(listOf("confirm" to UUID(22, 1), "cancel" to UUID(22, 2)), actions)
                current.value = large.copy(token = UUID(22, 33))
            }
            rule.onNodeWithTag("native-batch-documents").assertDoesNotExist()
            click("native-batch-documents-toggle")
            assertCount(activity, 8, 32)
            rule.onNodeWithTag("native-batch-document-8").assertDoesNotExist()
            assertActions()
            rule.onNodeWithTag("native-afirma-confirm").performClick()
            click("native-batch-documents-toggle")
            assertActions()
            rule.onNodeWithTag("native-afirma-cancel").performClick()
            rule.runOnIdle {
                assertEquals(listOf("confirm" to UUID(22, 1), "cancel" to UUID(22, 2),
                    "confirm" to UUID(22, 33), "cancel" to UUID(22, 33)), actions)
            }
        }
    }

    private fun assertCount(activity: ComponentActivity, shown: Int, size: Int) {
        rule.onNodeWithTag("native-batch-visible-count").performScrollTo()
            .assertTextEquals(activity.getString(R.string.wave22_batch_visible_count, shown, size))
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun assertActions() {
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
        rule.waitForIdle()
        rule.onNodeWithTag("native-afirma-confirm").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed().assertIsEnabled()
    }

    private fun prompt(size: Int): AfirmaConsentPrompt {
        val items = List(size) { index ->
            NativeBatchItem(if (index == 0) "" else "fixture-$index", "CAdES",
                if (index % 2 == 0) "sign" else "cosign", "YWJj", emptyMap())
        }
        val review = NativeBatchConsentReview.from(
            NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, false, items), localBatch = false,
        )
        return AfirmaConsentPrompt(
            UUID(22, size.toLong()), AfirmaConsentDetails("https://portal.example", "https://service.example",
                "batch", "CAdES", "SHA256withRSA", 128, null, batchItems = size,
                delegatedSigning = true, batchReview = review),
            AfirmaConsentPhase.REVIEW, "Demo", null,
        )
    }
}
