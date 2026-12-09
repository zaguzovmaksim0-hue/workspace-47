package dev.junta.firmamobile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.signing.ActualDocumentMetadata
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SensitiveSigningCopyObserver
import dev.junta.firmamobile.ui.BROWSER_NOTICE_TAG
import dev.junta.firmamobile.ui.BrowserNoticeBanner
import dev.junta.firmamobile.ui.JuntaStatusPill
import dev.junta.firmamobile.ui.JuntaTone
import dev.junta.firmamobile.ui.localFileSigningDialog
import dev.junta.firmamobile.ui.localSignatureShareIntent
import dev.junta.firmamobile.ui.theme.juntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave15LocalSignAndThemeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun retrySaveReturnsReadyStateRatherThanAReview() {
        val ready = LocalFileSigningState.Ready(1, "fixture.pdf", LocalSaveRetry.FAILED)
        val pending = mutableStateOf(false)
        val confirmations = mutableListOf<LocalFileSigningState>()
        withWave14Content({
            localFileSigningDialog(ready, pending.value, { confirmations += it }, {}, {})
        }) { activity ->
            val confirm = rule.onNodeWithTag("local-signing-confirm")
            confirm.assertTextContains(activity.getString(R.string.ux_w11_02_save_again))
            rule.onNodeWithText(activity.getString(R.string.ux_w11_02_save_failed))
                .performScrollTo().assertIsDisplayed()
            rule.runOnIdle { pending.value = true }
            confirm.assertIsNotEnabled()
            rule.runOnIdle { pending.value = false }
            repeat(2) { confirm.assertIsEnabled().performClick() }
            rule.runOnIdle {
                assertEquals(2, confirmations.size)
                confirmations.forEach { assertSame(ready, it) }
            }
        }
    }

    @Test
    fun savedCsigShareFailureKeepsFileAndChooseAnotherRemainsAvailable() {
        val destination = LocalSigningDestination("content://fixture/saved", "fixture.pdf.csig")
        val saved = LocalFileSigningState.Saved(destination)
        var choices = 0
        withWave14Content({
            localFileSigningDialog(saved, false, { error("Saved must not re-sign") }, { choices++ }, {})
        }) { activity ->
            rule.onNodeWithText(activity.getString(R.string.local_signing_saved)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
            rule.onNodeWithTag("local-signing-share").assertIsEnabled().performClick()
            // The internal UI entry point intentionally has a failing share callback by default.
            rule.onNodeWithText(activity.getString(R.string.ux_w11_02_share_failed))
                .performScrollTo().assertIsDisplayed()
            val intent = localSignatureShareIntent(destination)
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("application/pkcs7-signature", intent.type)
            assertEquals(Uri.parse(destination.uri), intent.clipData?.getItemAt(0)?.uri)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            rule.onNodeWithText(activity.getString(R.string.local_signing_choose)).performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(1, choices)
                assertEquals(destination, saved.destination)
            }
        }
    }

    @Test
    fun pdfReviewDisclosesDetachedScopeBeforeAnyPreviewLoad() {
        var loads = 0
        ActualDocumentMetadata(12, ByteArray(32), SensitiveSigningCopyObserver {}).use { metadata ->
            PdfPreviewSource(maxBytes = 1024) {
                loads++
                "%PDF-fixture".encodeToByteArray()
            }.use { preview ->
                val review = LocalFileSigningState.Review(1, "fixture.pdf", metadata, "Fixture Owner", preview)
                withWave14Content({
                    localFileSigningDialog(review, false, { error("Unexpected signing") }, {}, {})
                }) { activity ->
                    rule.onNodeWithText(activity.getString(R.string.local_signing_scope))
                        .performScrollTo().assertIsDisplayed()
                    rule.onNodeWithText(activity.getString(R.string.ux_w11_02_pdf_format))
                        .performScrollTo().assertIsDisplayed()
                    rule.onNodeWithTag("pdf-preview-show").performScrollTo().assertIsEnabled()
                    rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
                    rule.runOnIdle { assertEquals(0, loads) }
                }
            }
        }
    }

    @Test
    fun darkThemeRendersCalmNoticeAndStatusWithReadableRoles() {
        var retries = 0
        var readable = false
        val message = "Fixture status: waiting for response"
        withWave14Content({
            juntaFirmaTheme(darkTheme = true, dynamicColor = false) {
                val scheme = MaterialTheme.colorScheme
                SideEffect {
                    readable = scheme.background.luminance() < scheme.surface.luminance() &&
                        scheme.surface.luminance() < scheme.surfaceContainerHigh.luminance() &&
                        contrast(scheme.onSurface, scheme.surface) >= 4.5 &&
                        contrast(scheme.onSurfaceVariant, scheme.surfaceVariant) >= 4.5
                }
                Column {
                    BrowserNoticeBanner(message, { retries++ }, informational = true,
                        liveRegionMode = LiveRegionMode.Polite)
                    JuntaStatusPill("Waiting", JuntaTone.SKY)
                }
            }
        }) { activity ->
            rule.onNodeWithTag(BROWSER_NOTICE_TAG).assertIsDisplayed().assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
            )
            rule.onNodeWithText(message).assertIsDisplayed()
            rule.onNodeWithText("Waiting").assertIsDisplayed()
            rule.onNodeWithContentDescription(activity.getString(R.string.browser_retry)).performClick()
            rule.runOnIdle {
                assertTrue(readable)
                assertEquals(1, retries)
            }
        }
    }

    private fun contrast(first: Color, second: Color): Double {
        val a = first.luminance().toDouble()
        val b = second.luminance().toDouble()
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}
