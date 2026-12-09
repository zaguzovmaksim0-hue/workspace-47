package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.ActualDocumentMetadata
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSaveRetry
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.LocalSigningFailure
import dev.junta.firmamobile.signing.SensitiveSigningCopyObserver
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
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
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
class Wave19LocalSigningStagePresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun chooseAvailabilityCoversEveryStateAndPickerPendingValue() {
        ActualDocumentMetadata(128, ByteArray(32), SensitiveSigningCopyObserver {}).use { document ->
            val cases = listOf(
                LocalFileSigningState.Idle to true,
                LocalFileSigningState.Loading to false,
                LocalFileSigningState.Review(1, "input.pdf", document, "Fixture Owner") to true,
                LocalFileSigningState.Signing to false,
                LocalFileSigningState.Saving to false,
                LocalFileSigningState.Saved(null) to true,
                LocalFileSigningState.Saved(LocalSigningDestination("content://fixture/saved", "actual.csig")) to true,
            ) + LocalSaveRetry.entries.map { LocalFileSigningState.Ready(1, "input.pdf", it) to true } +
                LocalSigningFailure.entries.map { LocalFileSigningState.Failed(it) to true }
            for ((state, canChoose) in cases) {
                for (pending in listOf(false, true)) {
                    assertEquals(
                        "${state.javaClass.simpleName}, pending=$pending",
                        canChoose && !pending, LocalSigningPresentation.canChoose(state, pending),
                    )
                }
            }
        }
    }

    @Test
    fun reviewAtDoubleFontScaleHasOneLimitAndHashToggleNeverConfirms() {
        RuntimeEnvironment.setFontScale(2f)
        ActualDocumentMetadata(128, ByteArray(32), SensitiveSigningCopyObserver {}).use { document ->
            val review = LocalFileSigningState.Review(1, "long-administrative-document.pdf", document, "Fixture Owner")
            val displayed = mutableStateOf<LocalFileSigningState>(review)
            val pending = mutableStateOf(false)
            var confirms = 0
            rule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    JuntaFirmaTheme {
                        localFileSigningDialog(displayed.value, pending.value, { confirms++ }, {}, {})
                    }
                }
            }
            rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
            val hash = text(R.string.signing_document_sha256, document.sha256ForDisplay().orEmpty())
            val toggle = rule.onNodeWithTag("local-signing-details-toggle")
            rule.onAllNodesWithText("512 KiB", substring = true).assertCountEquals(1)
            rule.onNodeWithText(text(R.string.local_signing_scope)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("local-signing-name").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(text(R.string.signing_certificate, review.certificateOwner))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(hash).assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.onNodeWithText(hash).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("local-signing-confirm").assertIsDisplayed().assertIsEnabled()
            rule.onNodeWithTag("local-signing-cancel").assertIsDisplayed().assertIsEnabled()
            toggle.performScrollTo().performClick()
            rule.onNodeWithText(hash).assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(0, confirms)
                displayed.value = LocalFileSigningState.Review(2, "another.pdf", document, "Fixture Owner")
            }
            rule.onNodeWithText(hash).assertDoesNotExist()
            rule.runOnIdle { pending.value = true }
            rule.onNodeWithTag("local-signing-confirm").assertIsNotEnabled()
            rule.onNodeWithText(text(R.string.local_signing_choose)).assertDoesNotExist()
        }
    }

    private fun text(id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
