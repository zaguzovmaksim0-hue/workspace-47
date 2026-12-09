package dev.junta.firmamobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class Wave13AfirmaDialogsClarityTest {
    @Test fun countsKnownSuccessesWithoutPromotingFailedOrUnconfirmedSaves() {
        val done = "DONE_AND_SAVED"
        assertProgress(listOf("OK", done, done), 3, R.string.wave13_afirma_batch_all)
        assertProgress(listOf("OK", "ERROR_POST", "SKIPPED"), 1, R.string.wave13_afirma_batch_some)
        assertProgress(listOf("ERROR_PRE", "KO"), 0, R.string.wave13_afirma_batch_none)
        assertProgress(listOf("DONE_BUT_ERROR_SAVING", "DONE_BUT_NOT_SAVED_YET", "SAVE_ROLLBACKED"),
            0, R.string.wave13_afirma_batch_none)
    }

    @Test fun summaryDependsOnlyOnResultsNotDocumentNamesOrderOrSource() {
        val random = Random(13005)
        val statuses = listOf("OK", "DONE_AND_SAVED", "ERROR_PRE", "ERROR_POST", "KO", "SKIPPED", "NOT_STARTED",
            "NP", "DONE_BUT_SAVED_SKIPPED", "DONE_BUT_NOT_SAVED_YET", "DONE_BUT_ERROR_SAVING", "SAVE_ROLLBACKED", "UNKNOWN")
        repeat(500) {
            val codes = List(random.nextInt(1, 33)) { statuses.random(random) }
            val progress = afirmaBatchProgress(receipt(codes, NativeBatchReceipt.Origin.LOCAL))
            val shuffled = receipt(codes.shuffled(random), NativeBatchReceipt.Origin.SERVICE)
            assertEquals(progress, afirmaBatchProgress(shuffled))
            assertEquals(codes.size, progress.documents)
            assertEquals(codes.count { it == "OK" || it == "DONE_AND_SAVED" }, progress.positive)
            assertFalse(progress.toString().contains("document-"))
        }
    }

    @Test fun summaryShowsTheActualSiteAndOnlyDetailsRetainThePathNeitherContainsATicket() {
        val random = Random(13051)
        repeat(256) {
            val port = listOf("", ":443", ":8443").random(random)
            val host = "sede-${random.nextInt(10_000)}.example"
            val path = "/expedientes/${random.nextInt(10_000)}"
            val ticket = "never-display-${random.nextLong()}"
            val result = requireNotNull(afirmaReviewAddress("https://$host$port$path?ticket=$ticket"))
            val authority = if (port == ":8443") host + port else host
            assertEquals(authority, result.afirmaSite)
            assertEquals("https://$authority$path", result.toString())
            assertFalse(result.toString().contains(ticket))
        }
        listOf(null, "", "not a URL", "https://wrong.example@portal.example/a",
            "http://portal.example/a", "https://portal.example/a#sensitive").forEach {
            assertNull(afirmaReviewAddress(it))
        }
    }

    @Test fun fallbackExplanationsMatchExactParserCodesNotSimilarOrUnknownOnes() {
        val known = mapOf("invalid_base64" to R.string.wave13_afirma_check_document,
            "signature_format" to R.string.wave13_afirma_other_format, "missing_batch" to R.string.wave13_afirma_batch_request)
        val random = Random(91305)
        known.forEach { (code, resource) ->
            assertEquals(resource, afirmaFallbackExplanation(code))
            repeat(32) { assertNull(afirmaFallbackExplanation("${code}_${random.nextInt(1000)}")) }
        }
        assertNull(afirmaFallbackExplanation("missing_storage_url"))
        assertNull(afirmaFallbackExplanation("desktop_websocket_not_implemented_extra"))
    }

    @Test fun selectedSaveNameShowsOnlyARealSingleLineProviderName() {
        val good = "Justificante de presentación nº 3 – A Coruña.pdf"
        assertEquals(good, afirmaSelectedFileName(good))
        assertEquals("a".repeat(512), afirmaSelectedFileName("a".repeat(512)))
        listOf(null, "", "   ", "a".repeat(513), "\u0000", "\u202e", "\n", "\u2028", "\u2029").forEach {
            assertNull(afirmaSelectedFileName(it))
        }
        val random = Random(13052)
        repeat(128) {
            val separator = listOf('\u2028', '\u2029', '\n', '\r', '\u0085', '\u202e').random(random)
            val position = random.nextInt(good.length + 1)
            assertNull(afirmaSelectedFileName(good.take(position) + separator + good.drop(position)))
        }
    }

    private fun assertProgress(codes: List<String>, count: Int, label: Int) {
        val progress = afirmaBatchProgress(receipt(codes, NativeBatchReceipt.Origin.SERVICE))
        assertEquals(codes.size, progress.documents)
        assertEquals(count, progress.positive)
        assertEquals(label, progress.progressLabel)
    }

    private fun receipt(codes: List<String>, origin: NativeBatchReceipt.Origin) =
        NativeBatchReceipt(origin, codes.mapIndexed { index, status ->
            NativeBatchReceipt.Entry("document-$index", status, "detail-$index")
        })
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave13AfirmaDisclosureUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun knownFallbackStartsWithAnExplanationAndOnlyExpandsTheSupportCodeOnRequest() {
        val app = RuntimeEnvironment.getApplication()
        val reason = "pdf_data_expected"
        val prompt = AfirmaFallbackPrompt(UUID(0, 3), invalid = true, reason = reason)
        rule.setContent { JuntaFirmaTheme { NativeAfirmaFallbackDialog(prompt, {}, {}) } }
        rule.onNodeWithText(app.getString(R.string.wave13_afirma_check_document)).assertIsDisplayed()
        val diagnostic = app.getString(R.string.native_afirma_reason, reason)
        rule.onNodeWithText(diagnostic).assertDoesNotExist()
        rule.onNodeWithTag("wave13-afirma-details-toggle").performClick()
        rule.onNodeWithText(diagnostic).assertExists()
        rule.onNodeWithText(app.getString(R.string.native_afirma_official)).assertDoesNotExist()
    }

    @Test fun retrievalShowsPortalFirstAndDoesNotCarryExpandedDetailsToAnotherRequest() {
        val prompt = mutableStateOf(AfirmaRetrievalPrompt(UUID(0, 1), "https://sede.example",
            "https://firma.example/retrieve?ticket=secret-123", true, null))
        val app = RuntimeEnvironment.getApplication()
        rule.setContent {
            JuntaFirmaTheme { AfirmaRetrievalDialog(prompt.value, {}, {}) }
        }
        rule.onNodeWithText(app.getString(R.string.wave13_afirma_portal, "sede.example")).assertIsDisplayed()
        val endpoint = app.getString(R.string.afirma_retrieval_server, "https://firma.example/retrieve")
        rule.onNodeWithText(endpoint).assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-details-toggle").performClick()
        rule.onNodeWithText(endpoint).assertExists()
        rule.onAllNodesWithText("secret-123", substring = true).assertCountEquals(0)
        rule.runOnIdle { prompt.value = prompt.value.copy(token = UUID(0, 2)) }
        rule.onNodeWithText(endpoint).assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-cancel").assertIsDisplayed()
    }
}
