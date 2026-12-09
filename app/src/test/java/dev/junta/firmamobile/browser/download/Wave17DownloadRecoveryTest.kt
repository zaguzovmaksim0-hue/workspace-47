package dev.junta.firmamobile.browser.download

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class Wave17DownloadRecoveryTest {
    private val problems = DocumentDownloadProblem.entries + listOf(null)
    private val failures = mapOf(
        DocumentDownloadProblem.NETWORK to (R.string.wave17_download_network to R.string.wave17_download_hint_network),
        DocumentDownloadProblem.SERVER to (R.string.wave17_download_server to R.string.wave17_download_hint_server),
        DocumentDownloadProblem.STORAGE to (R.string.wave17_download_storage to R.string.wave17_download_hint_storage),
        DocumentDownloadProblem.CANCELLED to (R.string.wave17_download_cancelled to R.string.wave17_download_hint_server),
        DocumentDownloadProblem.AUTHENTICATION to (R.string.wave17_download_auth to R.string.wave17_download_hint_auth),
        DocumentDownloadProblem.NOT_DOCUMENT to
            (R.string.document_download_failed_not_document to R.string.wave17_download_hint_auth),
        DocumentDownloadProblem.TOO_LARGE to
            (R.string.document_download_failed_too_large to R.string.wave17_download_hint_large),
        DocumentDownloadProblem.REDIRECT to
            (R.string.document_download_failed_redirect to R.string.wave17_download_hint_redirect),
        null to (R.string.wave17_download_unknown to R.string.wave17_download_hint_server),
    )

    @Test fun exhaustiveStateProblemAndFormMatrix() {
        assertEquals(problems.toSet(), failures.keys)
        for (state in DocumentDownloadState.entries) for (problem in problems) for (form in listOf(false, true)) {
            val expectedStatus = when (state) {
                DocumentDownloadState.OFFER -> if (form) R.string.document_download_offer_form
                    else R.string.document_download_offer
                DocumentDownloadState.FETCHING -> R.string.document_download_fetching
                DocumentDownloadState.READY -> R.string.document_download_ready
                DocumentDownloadState.PICKING -> R.string.document_download_picking
                DocumentDownloadState.COPYING -> R.string.document_download_copying
                DocumentDownloadState.SAVED -> R.string.document_download_saved
                DocumentDownloadState.SAVE_FAILED -> R.string.document_download_save_failed
                DocumentDownloadState.FAILED -> failures.getValue(problem).first
                DocumentDownloadState.EXPIRED -> R.string.wave17_download_expired
            }
            val expectedHint = when (state) {
                DocumentDownloadState.FAILED -> failures.getValue(problem).second
                DocumentDownloadState.EXPIRED -> R.string.wave17_download_hint_expired
                DocumentDownloadState.SAVE_FAILED -> R.string.wave17_download_hint_save
                else -> null
            }
            val expectedClose = when (state) {
                DocumentDownloadState.FAILED, DocumentDownloadState.EXPIRED -> R.string.wave17_download_return_portal
                DocumentDownloadState.SAVED -> R.string.document_download_done
                DocumentDownloadState.PICKING -> null
                else -> R.string.document_download_cancel
            }
            assertEquals(expectedStatus, statusMessage(state, form, problem))
            assertEquals(expectedHint, recoveryHint(state, problem))
            assertEquals(expectedClose, downloadCloseLabel(state))
            assertEquals(state == DocumentDownloadState.OFFER, canStartDownload(state, true))
            assertFalse(canStartDownload(state, false))
            assertEquals(state in setOf(DocumentDownloadState.READY, DocumentDownloadState.SAVE_FAILED),
                canSaveDownload(state))
        }
        assertEquals(problems.size, failures.values.map { it.first }.toSet().size)
    }

    @Test fun seededTerminalPresentationsNeverOfferNetworkReplay() {
        val random = Random(1703)
        val terminal = listOf(DocumentDownloadState.FAILED, DocumentDownloadState.EXPIRED,
            DocumentDownloadState.SAVE_FAILED, DocumentDownloadState.SAVED)
        repeat(2048) {
            val state = terminal.random(random)
            val problem = problems.random(random)
            assertFalse(canStartDownload(state, random.nextBoolean()))
            assertEquals(state == DocumentDownloadState.SAVE_FAILED, canSaveDownload(state))
            assertEquals(statusMessage(state, false, problem), statusMessage(state, true, problem))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w360dp-h640dp")
class Wave17DownloadRecoveryLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun recoveryAndReturnRemainReachableAtDoubleFontInCompactViewport() {
        var closes = 0
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MaterialTheme {
                    Box(Modifier.size(280.dp, 360.dp)) {
                        DocumentDownloadScreen(null,
                            DownloadPresentation(DocumentDownloadState.FAILED, 100, DocumentDownloadProblem.NETWORK),
                            onStart = { error("No network replay") }, onSave = { error("No staged copy") },
                            onClose = { closes++ })
                    }
                }
            }
        }
        rule.onNodeWithTag("download-start").assertDoesNotExist()
        rule.onNodeWithTag("download-save").assertDoesNotExist()
        rule.onNodeWithTag("download-recovery-hint").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("download-close").performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertEquals(1, closes) }
    }
}
