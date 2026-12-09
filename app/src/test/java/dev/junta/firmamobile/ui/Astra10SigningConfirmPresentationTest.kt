package dev.junta.firmamobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.BatchSigningDocumentReview
import dev.junta.firmamobile.signing.BatchSigningFormat
import dev.junta.firmamobile.signing.NormalizedBatchSigningDocument
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Astra10SigningConfirmPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun onlyTheCurrentEightAreRenderedAndTextFitsAtDoubleScale() {
        RuntimeEnvironment.setFontScale(2f)
        val current = mutableStateOf(batch(1, 9))
        var actions = 0
        rule.setContent {
            JuntaFirmaTheme { SigningConfirmationDialog(current.value, { actions++ }, { actions++ }) }
        }
        openDocuments()
        rule.onNodeWithTag("signing-batch-document-7").assertExists()
        rule.onNodeWithTag("signing-batch-document-8").assertDoesNotExist()
        rule.onNodeWithTag("signing-batch-page-previous").assertIsNotEnabled()
        checkTextLayout()
        rule.onNodeWithTag("signing-batch-page-next").performScrollTo().performClick()
        rule.onNodeWithTag("signing-batch-document-0").assertDoesNotExist()
        rule.onNodeWithTag("signing-batch-document-8").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("signing-batch-page-next").assertIsNotEnabled()
        rule.onNodeWithTag("signing-confirmation-confirm").assertIsDisplayed()
        rule.onNodeWithTag("signing-confirmation-cancel").assertIsDisplayed()

        rule.runOnIdle { current.value = batch(2, 9) }
        rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
        openDocuments()
        rule.onNodeWithTag("signing-batch-document-0").assertExists()
        rule.onNodeWithTag("signing-batch-document-8").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, actions) }
    }

    @Test fun smallBatchesDoNotShowPageNavigation() {
        val current = mutableStateOf(batch(1, 1))
        rule.setContent { JuntaFirmaTheme { SigningConfirmationDialog(current.value, {}, {}) } }
        for (count in listOf(1, 8)) {
            rule.runOnIdle { current.value = batch(count.toLong(), count) }
            openDocuments()
            rule.onNodeWithTag("signing-batch-document-${count - 1}").assertExists()
            rule.onNodeWithTag("signing-batch-page-range").assertDoesNotExist()
            rule.onNodeWithTag("signing-batch-page-previous").assertDoesNotExist()
            rule.onNodeWithTag("signing-batch-page-next").assertDoesNotExist()
        }
    }

    @Test fun seededPagesCoverEachDocumentExactlyOnceInOrderAndClampBadIndices() {
        val random = Random(10_801)
        val counts = listOf(0, 1, 8, 9, 25, 100, 128) + List(256) { random.nextInt(0, 129) }
        for (count in counts) {
            val pages = (0 until (count + 7) / 8).map { signingBatchPage(count, it) }
            assertEquals((0 until count).toList(), pages.flatMap { it.toList() })
            assertTrue(pages.all { it.count() in 1..8 })
            assertEquals(pages.firstOrNull() ?: IntRange.EMPTY, signingBatchPage(count, Int.MIN_VALUE))
            assertEquals(pages.lastOrNull() ?: IntRange.EMPTY, signingBatchPage(count, Int.MAX_VALUE))
            val probe = random.nextInt(-200, 200)
            val expected = if (pages.isEmpty()) IntRange.EMPTY else pages[probe.coerceIn(pages.indices)]
            assertEquals(expected, signingBatchPage(count, probe))
        }
        assertEquals(Int.MAX_VALUE - 1, signingBatchPage(Int.MAX_VALUE, Int.MAX_VALUE).last)
    }

    private fun openDocuments() = rule.onNodeWithTag("signing-batch-documents-toggle").performScrollTo().performClick()

    private fun checkTextLayout() {
        val nodes = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val results = mutableListOf<TextLayoutResult>()
        rule.runOnIdle {
            nodes.forEach { node ->
                val read = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                if (read != null) assertTrue(read(results))
            }
        }
        assertTrue(results.any { it.layoutInput.text.text.contains("anexo-") && it.lineCount > 1 })
        results.forEach { layout ->
            assertFalse("Overflow: ${layout.layoutInput.text.text}", layout.hasVisualOverflow)
        }
    }

    private fun batch(id: Long, count: Int) = SigningUiState.AwaitingConfirmation(
        requestId = UUID(0L, id), siteHost = "sede.agenciatributaria.gob.es", profileName = "Sede",
        compatibilityStatus = CompatibilityStatus.VERIFIED_E2E, safeDescription = "Firma por lotes",
        format = "CAdES", algorithm = "SHA1withRSA", certificateOwner = "María del Mar García Fernández",
        requiresLegacySha1Warning = true,
        batchDocumentReview = BatchSigningDocumentReview((1..count).map {
            NormalizedBatchSigningDocument(
                "anexo-solicitud-documentación-complementaria-$it", "fixture", BatchSigningFormat.CADES,
            )
        }),
    )
}
