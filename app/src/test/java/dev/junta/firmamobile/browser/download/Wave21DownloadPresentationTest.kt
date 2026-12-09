package dev.junta.firmamobile.browser.download

import android.text.format.Formatter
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
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.download.DownloadPresentationUi.collapseDownloadSource
import dev.junta.firmamobile.browser.download.DownloadPresentationUi.downloadSizeLabel
import dev.junta.firmamobile.testing.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Wave21DownloadPresentationTest {
    @get:Rule val rule = createComposeRule()
    private val sizes = listOf(0L, 1023L, 1024L, 1048576L, Long.MAX_VALUE)

    @Test fun stateProblemAndSizeMatrixPreservesManualRecovery() {
        val prepared = setOf(DocumentDownloadState.READY, DocumentDownloadState.PICKING,
            DocumentDownloadState.SAVE_FAILED)
        val terminal = setOf(DocumentDownloadState.FAILED, DocumentDownloadState.EXPIRED)
        for (state in DocumentDownloadState.entries) {
            for (problem in DocumentDownloadProblem.entries + listOf(null)) {
                for (size in sizes) {
                    val expected = when {
                        state == DocumentDownloadState.FETCHING -> R.string.wave21_download_received_size
                        state in prepared -> R.string.wave21_download_prepared_size
                        else -> null
                    }
                    assertEquals(expected, downloadSizeLabel(state, size))
                    assertEquals(state == DocumentDownloadState.OFFER, canStartDownload(state, true))
                    assertFalse(canStartDownload(state, false))
                    assertEquals(state == DocumentDownloadState.READY || state == DocumentDownloadState.SAVE_FAILED,
                        canSaveDownload(state))
                    assertEquals(state == DocumentDownloadState.PICKING, downloadCloseLabel(state) == null)
                    assertEquals(state in prepared || state in setOf(DocumentDownloadState.COPYING,
                        DocumentDownloadState.SAVED), collapseDownloadSource(state))
                    if (state in terminal || state == DocumentDownloadState.SAVE_FAILED) {
                        assertNotNull(recoveryHint(state, problem))
                        assertEquals(statusMessage(state, false, problem), statusMessage(state, true, problem))
                    }
                    if (state in terminal) {
                        assertEquals(R.string.wave17_download_return_portal, downloadCloseLabel(state))
                    }
                }
            }
        }
        assertEquals(null, downloadSizeLabel(DocumentDownloadState.FETCHING, -1))
        assertNotEquals(statusMessage(DocumentDownloadState.FETCHING, false, null),
            statusMessage(DocumentDownloadState.COPYING, false, null))
    }

    @Test fun nativeLayoutKeepsActionsVisibleAndSeparatesReceivedFromSaving() {
        val context = RuntimeEnvironment.getApplication()
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://portal.other.example/page", "https://download.synthetic.example/receipt",
            "Receipt.pdf", "application/pdf", 0, "Synthetic", null,
        ))
        val longName = "Justificante de presentación electrónica ".repeat(12) + ".pdf"
        val presentation = mutableStateOf(DownloadPresentation(DocumentDownloadState.READY, 1024, fileName = longName))
        var saves = 0
        var closes = 0
        try {
            rule.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 580.dp)) {
                            DocumentDownloadScreen(plan, presentation.value,
                                onStart = { error("No replay") }, onSave = { saves++ }, onClose = { closes++ })
                        }
                    }
                }
            }
            val save = rule.onNodeWithTag("download-save")
            val close = rule.onNodeWithTag("download-close")
            val status = rule.onNodeWithTag("download-status")
            val size = rule.onNodeWithTag("download-size")
            val toggle = rule.onNodeWithTag("download-source-toggle")
            val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            save.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            close.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            status.assert(polite).assertIsDisplayed()
            rule.onNodeWithTag("download-source").assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.onNodeWithTag("download-source").performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            rule.onNodeWithTag("download-source").assertDoesNotExist()
            save.assertIsDisplayed().performClick()

            for (bytes in sizes) {
                rule.runOnIdle {
                    presentation.value = DownloadPresentation(DocumentDownloadState.FETCHING, bytes, fileName = longName)
                }
                size.performScrollTo().assertTextEquals(context.getString(R.string.wave21_download_received_size,
                    Formatter.formatShortFileSize(context, bytes)))
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                status.assert(polite)
                close.assertIsDisplayed()
            }
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.PICKING, 1024) }
            save.assertDoesNotExist()
            close.assertDoesNotExist()
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.COPYING, 1024) }
            size.assertDoesNotExist()
            status.assertTextEquals(context.getString(R.string.document_download_copying))
            close.assertIsDisplayed()
            rule.runOnIdle { presentation.value = DownloadPresentation(DocumentDownloadState.SAVE_FAILED, 1024) }
            rule.onNodeWithTag("download-recovery-hint").performScrollTo().assertIsDisplayed()
            save.assertIsDisplayed().performClick()
            close.assertIsDisplayed().performClick()
            rule.runOnIdle {
                assertEquals(2, saves)
                assertEquals(1, closes)
                assertTrue(presentation.value.state == DocumentDownloadState.SAVE_FAILED)
            }
        } finally {
            plan.discard()
        }
    }
}
