package dev.junta.firmamobile

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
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
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.ui.AfirmaSaveDestination
import dev.junta.firmamobile.ui.NativeAfirmaSaveDialog
import dev.junta.firmamobile.ui.NativeAfirmaSaveFlow
import dev.junta.firmamobile.ui.SaveExecution
import dev.junta.firmamobile.ui.SavePickerLedger
import java.io.ByteArrayOutputStream
import java.net.URI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave19AfirmaSavePresentationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun localFailureAndPageHandoffRemainIndependentWithoutNetwork() {
        val gate = CompletableDeferred<Unit>()
        var launches = 0
        var replies = 0
        var releases = 0
        val filename = "receipt.pdf"
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var flow: NativeAfirmaSaveFlow
            lateinit var ledger: SavePickerLedger
            lateinit var label: (Int) -> String
            scenario.onActivity { activity ->
                label = { activity.getString(it) }
                ledger = SavePickerLedger(mutableStateOf(null))
                flow = NativeAfirmaSaveFlow(CoroutineScope(Dispatchers.Main.immediate),
                    object : AfirmaSaveDestination {
                        override fun displayName(uri: Uri) = filename
                        override fun open(uri: Uri) = object : ByteArrayOutputStream() {
                            override fun flush() { error("Synthetic write failure") }
                        }
                    }, ledger, { gate.await() }, SaveExecution(now = { 0L }, ioDispatcher = Dispatchers.Unconfined)) { true }
                val endpoint = URI("https://portal.example.invalid/storage")
                val request = AfirmaSaveInvocation(
                    AfirmaSaveDetails.create("https://portal.example.invalid", endpoint, mapOf(
                        "filename" to filename, "title" to "Synthetic title",
                    )), "synthetic-id", endpoint, byteArrayOf(42), AfirmaSaveProtocol.LEGACY,
                )
                assertTrue(flow.offer(request, { true }, { releases++ }) {
                    AfirmaResultTransport { _, _, result ->
                        assertTrue(result.startsWith("SAF_05"))
                        replies++
                        AfirmaDeliveryResult.HANDED_TO_PAGE
                    }
                })
                activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                        MaterialTheme { NativeAfirmaSaveDialog(flow) { launches++ } }
                    }
                }
            }
            rule.onNodeWithText("Synthetic title").assertDoesNotExist()
            rule.onNodeWithTag("afirma-save-details-toggle").performScrollTo().performClick()
            rule.onNodeWithText("Synthetic title").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("afirma-save-confirm").performClick()
            rule.runOnIdle { ledger.deliver(Uri.parse("content://fixture/receipt")) }
            rule.onNodeWithTag("afirma-save-working").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            rule.onNodeWithTag("afirma-save-progress").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            rule.onNodeWithTag("afirma-save-return").assertDoesNotExist()
            rule.runOnIdle { gate.complete(Unit) }
            rule.onNodeWithTag("afirma-save-local-status").performScrollTo()
                .assertTextEquals(label(R.string.afirma_save_failed))
            rule.onNodeWithTag("afirma-save-portal-status").performScrollTo()
                .assertTextEquals(label(R.string.afirma_save_handed_to_page))
            rule.onNodeWithText(label(R.string.wave19_save_saved)).assertDoesNotExist()
            rule.onNodeWithTag("afirma-save-return").assertIsDisplayed().performClick()
            rule.runOnIdle {
                ledger.deliver(null)
                flow.invalidate()
                assertEquals(1, launches)
                assertEquals(1, replies)
                assertEquals(1, releases)
                assertNull(flow.pending)
            }
        }
    }
}
