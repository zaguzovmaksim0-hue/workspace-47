package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.browser.download.DocumentDownloadPlan
import dev.junta.firmamobile.browser.download.DocumentDownloadProblem
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DownloadPresentation
import dev.junta.firmamobile.browser.download.FormEntry
import dev.junta.firmamobile.browser.download.FormSubmission
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave17DownloadRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun stateTransitionsKeepProgressQuietAndRecoveryManual() {
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://download.synthetic.example/page", "https://download.synthetic.example/receipt",
            "Receipt.pdf", "application/pdf", 123, "Synthetic", null,
            form = checkNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("synthetic", "1")))),
        ))
        check(plan.replaysForm)
        val presentation = mutableStateOf(DownloadPresentation(DocumentDownloadState.FETCHING, 10))
        var saves = 0
        var closes = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var label: (Int) -> String
            lateinit var bytes: (Long) -> String
            scenario.onActivity { activity ->
                label = { activity.getString(it) }
                bytes = { activity.getString(R.string.wave21_download_received_size,
                    android.text.format.Formatter.formatShortFileSize(activity, it)) }
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                        MaterialTheme {
                            Box(Modifier.size(300.dp, 400.dp)) {
                                DocumentDownloadScreen(plan, presentation.value,
                                    onStart = { error("No network request") },
                                    onSave = { saves++ }, onClose = { closes++ })
                            }
                        }
                    }
                }
            }
            val status = rule.onNodeWithTag("download-status")
            val close = rule.onNodeWithTag("download-close")
            val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            status.assert(polite).assertTextEquals(label(R.string.document_download_fetching))
            close.assertTextEquals(label(R.string.document_download_cancel))
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.FETCHING, 20) }
            status.assert(polite).assertTextEquals(label(R.string.document_download_fetching))
            rule.onNodeWithText(bytes(20)).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

            for (state in listOf(DocumentDownloadState.FAILED, DocumentDownloadState.EXPIRED)) {
                rule.runOnIdle {
                    presentation.value = DownloadPresentation(state, 20, DocumentDownloadProblem.AUTHENTICATION)
                }
                status.performScrollTo().assert(polite).assertTextEquals(label(
                    if (state == DocumentDownloadState.FAILED) R.string.wave17_download_auth
                    else R.string.wave17_download_expired,
                ))
                rule.onNodeWithTag("download-recovery-hint").performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(label(R.string.wave17_download_no_replay)).performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("download-start").assertDoesNotExist()
                rule.onNodeWithTag("download-save").assertDoesNotExist()
                close.performScrollTo().assertTextEquals(label(R.string.wave17_download_return_portal)).performClick()
            }
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.COPYING, 20) }
            close.performScrollTo().assertTextEquals(label(R.string.document_download_cancel))
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.SAVE_FAILED, 20) }
            status.performScrollTo().assert(polite).assertTextEquals(label(R.string.document_download_save_failed))
            rule.onNodeWithTag("download-start").assertDoesNotExist()
            rule.onNodeWithTag("download-recovery-hint").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("download-save").performScrollTo().performClick()
            rule.runOnIdle { assertEquals(1, saves); assertEquals(2, closes) }
        }
        plan.discard()
    }
}
