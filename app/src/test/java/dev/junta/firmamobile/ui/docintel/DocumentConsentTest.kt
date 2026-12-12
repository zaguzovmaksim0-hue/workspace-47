package dev.junta.firmamobile.ui.docintel

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DownloadPresentation
import dev.junta.firmamobile.browser.download.SavedDownloadActions
import dev.junta.firmamobile.docintel.SyntheticOfficialPdf
import dev.junta.firmamobile.testing.createComposeRule
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
@Config(sdk = [33], qualifiers = "es-rES-w390dp-h720dp", application = Application::class)
class DocumentConsentTest {
    @get:Rule val rule = createComposeRule()
    private val files = DocumentFixture()
    private val picker = SyntheticPicker()

    @Before fun start() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
        files.install()
    }

    @After fun cleanup() = files.close()

    @Test fun onlyTheExplicitCsvActionCanReplaceTheClipboard() {
        val clip = checkNotNull(RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java))
        clip.setPrimaryClip(ClipData.newPlainText("temporary", "synthetic canary"))
        open()
        await("docintel-copy-csv")
        assertEquals("synthetic canary", clip.primaryClip?.getItemAt(0)?.text)
        click("docintel-copy-csv")
        val copied = checkNotNull(clip.primaryClip)
        assertEquals(1, copied.itemCount)
        assertEquals("TestA123456789BX", copied.getItemAt(0).text.toString())
        assertTrue(copied.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
        assertNull(copied.getItemAt(0).uri)
        assertEquals(0, picker.requests.size)
    }

    @Test fun explicitEffectiveDateAndLocalCalendarAreRequiredBeforeAnAnonymousFileCanBeSaved() {
        open()
        openEstimate()
        val calculate = rule.onNodeWithTag("docintel-calculate")
        calculate.assertIsNotEnabled()
        click("docintel-common-rule")
        click("docintel-registry")
        calculate.assertIsNotEnabled()
        date("31022026")
        calculate.assertIsNotEnabled()
        date("10042026")
        calculate.assertIsNotEnabled()
        click("docintel-confirm-date")
        click("docintel-calculate")
        rule.onNodeWithTag("docintel-estimate").assertTextContains("15/04/2026", substring = true)
        assertEquals(0, picker.requests.size)
        click("docintel-export")
        awaitPicker()
        val intent = picker.requests.single().second
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("text/calendar", intent.type)
        assertEquals("recordatorio.ics", intent.getStringExtra(Intent.EXTRA_TITLE))
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertNull(intent.data)
        assertNull(intent.clipData)
        assertEquals(0, files.writes.get())
        rule.runOnIdle { picker.complete(files.outputUri) }
        await("docintel-saved")
        assertFalse(files.mainThreadIo.get())
        val ics = files.output.readText()
        assertTrue(ics.contains("DTSTART;VALUE=DATE:20260415\r\n"))
        assertTrue(ics.contains("CLASS:PRIVATE\r\n"))
        for (privateValue in listOf("TestA", "DEMO-", "receipt.pdf", "content://", "@example.org", "20260410")) {
            assertFalse(ics.contains(privateValue))
        }
        assertEquals(1, files.writes.get())
    }

    @Test fun aChangeOfMunicipalityOrDateRetractsTheEstimateAndInvalidatesAnOpenExport() {
        open()
        openEstimate()
        click("docintel-common-rule")
        click("docintel-counter")
        date("08052026")
        click("docintel-confirm-date")
        click("docintel-residence-JEREZ_DE_LA_FRONTERA")
        rule.onNodeWithTag("docintel-calculate").assertIsNotEnabled()
        click("docintel-authority-CADIZ")
        click("docintel-calculate")
        rule.onNodeWithTag("docintel-estimate").assertTextContains("14/05/2026", substring = true)
        click("docintel-export")
        awaitPicker()
        click("docintel-authority-unknown")
        rule.onNodeWithTag("docintel-estimate").assertDoesNotExist()
        rule.onNodeWithTag("docintel-export").assertDoesNotExist()
        rule.runOnIdle { picker.complete(files.outputUri) }
        rule.waitForIdle()
        assertEquals(0, files.writes.get())
        click("docintel-registry")
        date("09052026")
        rule.onNodeWithTag("docintel-calculate").assertIsNotEnabled()
    }

    @Test fun explicitTaxOrIncompleteTextDoesNotOfferAnEstimateOrFile() {
        files.input.writeBytes(SyntheticOfficialPdf.create(
            "Agencia Tributaria\nPlazo de un mes desde el día siguiente al de la notificación.",
        ))
        open()
        await("docintel-reading-scope")
        rule.onNodeWithTag("docintel-estimate-action").assertDoesNotExist()
        rule.onNodeWithTag("docintel-export").assertDoesNotExist()
        assertEquals(0, picker.requests.size)
    }

    private fun open() {
        val saved = checkNotNull(SavedDownloadActions.confirmed(files.inputUri, "receipt.pdf", "application/pdf", files.input.length()))
        val presentation = DownloadPresentation(DocumentDownloadState.SAVED, files.input.length(), saved = saved)
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker.owner) {
                MaterialTheme {
                    DocumentDownloadScreen(null, presentation, onStart = { error("Cannot replay") },
                        onSave = { error("No second receipt") }, onClose = {})
                }
            }
        }
        click("docintel-entry")
    }

    private fun openEstimate() {
        await("docintel-reading-scope")
        click("docintel-estimate-action")
        rule.onNodeWithTag("docintel-export").assertDoesNotExist()
    }

    private fun awaitPicker() {
        rule.waitUntil(timeoutMillis = 10_000) { picker.requests.size == 1 }
    }

    private fun date(value: String) {
        rule.onNodeWithTag("docintel-date").performScrollTo().performTextReplacement(value)
    }

    private fun await(tag: String) {
        rule.waitUntil(timeoutMillis = 10_000) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private class SyntheticPicker : ActivityResultRegistry() {
        val requests = CopyOnWriteArrayList<Pair<Int, Intent>>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = this@SyntheticPicker
        }

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            requests += requestCode to contract.createIntent(RuntimeEnvironment.getApplication(), input)
        }

        fun complete(uri: Uri) {
            dispatchResult(requests.single().first, Activity.RESULT_OK, Intent().setData(uri))
        }
    }
}
