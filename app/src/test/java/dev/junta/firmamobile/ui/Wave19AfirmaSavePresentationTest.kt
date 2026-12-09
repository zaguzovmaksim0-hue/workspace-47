package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.testing.createComposeRule
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class Wave19AfirmaSavePresentationTest {
    @Test fun fullLocalDeliveryMatrixKeepsIndependentOutcomes() {
        val local = mapOf(
            AfirmaSaveOutcome.SAVED to R.string.wave19_save_saved,
            AfirmaSaveOutcome.FAILED to R.string.afirma_save_failed,
            AfirmaSaveOutcome.CANCELLED to R.string.afirma_save_cancelled,
            null to R.string.wave19_save_unknown,
        )
        val portal = mapOf(
            AfirmaDeliveryResult.ACKNOWLEDGED to R.string.native_afirma_stored,
            AfirmaDeliveryResult.HANDED_TO_PAGE to R.string.afirma_save_handed_to_page,
            AfirmaDeliveryResult.NOT_SENT to R.string.wave19_save_not_sent,
            AfirmaDeliveryResult.REJECTED to R.string.native_afirma_rejected,
            AfirmaDeliveryResult.UNCERTAIN to R.string.wave19_save_uncertain,
        )
        assertEquals(AfirmaSaveOutcome.entries.toSet(), local.keys.filterNotNull().toSet())
        assertEquals(AfirmaDeliveryResult.entries.toSet(), portal.keys)
        for ((outcome, localText) in local) for ((delivery, portalText) in portal) {
            for (expectsReply in listOf(true, false)) {
                assertEquals(localText, saveOutcomeText(outcome))
                assertEquals(portalText, saveDeliveryText(delivery, expectsReply))
                assertNotEquals(localText, portalText)
            }
        }
        assertEquals(R.string.wave19_save_uncertain, saveDeliveryText(null, true))
        assertEquals(R.string.wave19_save_no_reply, saveDeliveryText(null, false))
        assertNotEquals(saveOutcomeText(null), saveOutcomeText(AfirmaSaveOutcome.SAVED))
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
// Native font metrics are required to verify wrapping and clipping at large font scales.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Wave19AfirmaSaveLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun compactReviewAndFinishedAtDoubleFontDoNotRepeatCallbacks() {
        RuntimeEnvironment.setFontScale(2f)
        val filename = "justificante-" + "a".repeat(90) + ".pdf"
        val ledger = SavePickerLedger(mutableStateOf(null))
        val flow = NativeAfirmaSaveFlow(CoroutineScope(Dispatchers.Unconfined),
            object : AfirmaSaveDestination {
                override fun displayName(uri: Uri) = filename
                override fun open(uri: Uri) = ByteArrayOutputStream()
            }, ledger, {}, SaveExecution(now = { 0L }, ioDispatcher = Dispatchers.Unconfined)) { true }
        val request = AfirmaSaveInvocation(
            AfirmaSaveDetails("https://portal.example", null, filename, "application/pdf",
                "Synthetic title", "Synthetic description"),
            null, null, byteArrayOf(42), AfirmaSaveProtocol.LEGACY,
        )
        var releases = 0
        var launches = 0
        assertTrue(flow.offer(request, { true }, { releases++ }) { error("No network") })
        val pending = checkNotNull(flow.pending)
        val context = RuntimeEnvironment.getApplication()
        assertEquals(320, context.resources.configuration.screenWidthDp)
        assertEquals(2f, context.resources.configuration.fontScale, 0.001f)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MaterialTheme { NativeAfirmaSaveDialog(flow) { launches++ } }
            }
        }
        assertTextFits(context.getString(R.string.afirma_save_suggested_name, filename), multiline = true)
        assertTextFits(context.getString(R.string.afirma_save_review))
        rule.onNodeWithText("Synthetic title").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-details-toggle").performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
        assertTextFits("Synthetic title")
        rule.onNodeWithTag("afirma-save-details-toggle").performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
        rule.onNodeWithText("Synthetic title").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-confirm").assertIsDisplayed().assertHasClickAction().performClick()
        rule.runOnIdle {
            assertNull(flow.beginPicker(pending))
            ledger.deliver(Uri.parse("content://fixture/save"))
            ledger.deliver(Uri.parse("content://fixture/save"))
        }
        rule.onNodeWithTag("afirma-save-local-status").performScrollTo().assertIsDisplayed()
        assertTextFits(context.getString(R.string.wave19_save_saved))
        assertTextFits(context.getString(R.string.wave19_save_saved_name, filename), multiline = true)
        rule.onNodeWithTag("afirma-save-portal-status").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("afirma-save-confirm").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-return").assertIsDisplayed().assertHasClickAction().performClick()
        rule.runOnIdle {
            flow.invalidate()
            assertNull(flow.pending)
            assertEquals(1, launches)
            assertEquals(1, releases)
        }
    }

    private fun assertTextFits(text: String, multiline: Boolean = false) {
        val node = rule.onNodeWithText(text, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("Missing text layout: $text", results.isNotEmpty())
        results.forEach { layout ->
            assertEquals(2f, layout.layoutInput.density.fontScale, 0.001f)
            assertFalse(
                "Clipped: $text; visual=${layout.hasVisualOverflow}, width=${layout.didOverflowWidth}, " +
                    "height=${layout.didOverflowHeight}, size=${layout.size}, lines=${layout.lineCount}",
                layout.hasVisualOverflow,
            )
            assertTrue("Empty text layout: $text", layout.lineCount > 0)
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
            if (multiline) assertTrue("Expected wrapped filename: $text", layout.lineCount > 1)
        }
    }

}
