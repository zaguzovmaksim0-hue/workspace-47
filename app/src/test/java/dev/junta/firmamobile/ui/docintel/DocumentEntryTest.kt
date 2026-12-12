package dev.junta.firmamobile.ui.docintel

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DownloadPresentation
import dev.junta.firmamobile.browser.download.SavedDownloadActions
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.ui.offlineverification.SafOfflineDocument
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "es-rES-w720dp-h720dp", application = Application::class)
class DocumentEntryTest {
    @get:Rule val rule = createComposeRule()
    private val files = DocumentFixture()

    @Before fun setup() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
        files.install()
    }

    @After fun cleanup() = files.close()

    @Test fun savedDownloadReadsOnlyOnDemandAndNeverReplaysTheForm() {
        showReceipt(240, 228)
        assertEquals(0, files.reads.get())
        for (tag in listOf("download-open", "download-share", "docintel-entry", "download-close")) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        click("docintel-entry")
        await("docintel-copy-csv")
        rule.onNodeWithText("TestA123456789BX").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("3 días hábiles").performScrollTo().assertIsDisplayed()
        assertEquals(1, files.reads.get())
        click("docintel-close")
        rule.onNodeWithTag("docintel-copy-csv").assertDoesNotExist()
        rule.onNodeWithTag("download-open").performScrollTo().assertIsDisplayed()
        assertFalse(files.mainThreadIo.get())
    }

    @Test fun verifiedPdfPathReopensOnlyTheCommittedInputWithoutChangingTheVerdict() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        lateinit var owner: OfflineVerificationController
        rule.setContent {
            val scope = rememberCoroutineScope()
            owner = remember(scope) { OfflineVerificationController(scope) }
            MaterialTheme {
                OfflineVerificationDialog(owner, onPickCms = {
                    val token = checkNotNull(owner.beginSelection(OfflineInputKind.CMS))
                    owner.completeSelection(token, SafOfflineDocument(resolver, files.inputUri))
                }, onPickOriginal = { error("No second file") }, onDismiss = {})
            }
        }
        rule.onNodeWithTag("docintel-entry").assertDoesNotExist()
        click("offline-verification-pick-cms")
        rule.onNodeWithTag("docintel-entry").assertDoesNotExist()
        rule.onNodeWithTag("offline-verification-verify").performClick()
        await("offline-verification-result")
        val verdict = owner.state.value
        assertEquals(1, files.reads.get())
        click("docintel-entry")
        await("docintel-copy-csv")
        assertEquals(2, files.reads.get())
        assertEquals(verdict, owner.state.value)
        rule.runOnIdle { owner.cancel() }
        rule.onNodeWithTag("docintel-copy-csv").assertDoesNotExist()
        rule.onNodeWithTag("docintel-entry").assertDoesNotExist()
        assertFalse(files.mainThreadIo.get())
    }

    private fun showReceipt(width: Int, height: Int) {
        val saved = checkNotNull(SavedDownloadActions.confirmed(files.inputUri, "receipt.pdf", "application/pdf", files.input.length()))
        val presentation = DownloadPresentation(DocumentDownloadState.SAVED, files.input.length(), saved = saved)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MaterialTheme {
                    Box(Modifier.size(width.dp, height.dp)) {
                        DocumentDownloadScreen(null, presentation, onStart = { error("No replay") },
                            onSave = { error("No second save") }, onClose = {})
                    }
                }
            }
        }
    }

    private fun await(tag: String) {
        rule.waitUntil(timeoutMillis = 10_000) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
    }
}
