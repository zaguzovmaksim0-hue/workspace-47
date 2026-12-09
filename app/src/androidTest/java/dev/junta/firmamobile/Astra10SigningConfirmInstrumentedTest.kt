package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.BatchSigningDocumentReview
import dev.junta.firmamobile.signing.BatchSigningFormat
import dev.junta.firmamobile.signing.NormalizedBatchSigningDocument
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.SigningConfirmationDialog
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Astra10SigningConfirmInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun largeBatchPagesWithoutSigningAndResetsOnTheNextRequest() = withLargeSystemText {
        val current = mutableStateOf(batch(1))
        val decisions = mutableListOf<String>()
        withWave14Content({
            SigningConfirmationDialog(current.value, { decisions += "confirmed" }, { decisions += "cancelled" })
        }) { activity ->
            assertEquals(2f, activity.resources.configuration.fontScale, 0f)
            click("signing-batch-documents-toggle")
            rule.onNodeWithTag("signing-batch-document-8").assertDoesNotExist()
            click("signing-batch-page-next")
            rule.onNodeWithTag("signing-batch-page-range").assertTextEquals(
                activity.getString(R.string.astra10_signing_page_range, 9, 9, 9),
            )
            rule.onNodeWithTag("signing-batch-page-next").assertIsNotEnabled()
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithTag("signing-batch-document-8").performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().hasVisualOverflow)
            click("signing-batch-page-previous")
            rule.onNodeWithTag("signing-batch-document-0").assertExists()
            click("signing-batch-page-next")
            rule.runOnIdle { current.value = batch(2) }
            rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
            click("signing-batch-documents-toggle")
            rule.onNodeWithTag("signing-batch-page-previous").assertIsNotEnabled()
            rule.onNodeWithTag("signing-batch-document-0").assertExists()
            rule.onNodeWithTag("signing-confirmation-confirm").assertIsDisplayed()
            rule.onNodeWithTag("signing-confirmation-cancel").assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(listOf("cancelled"), decisions) }
        }
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()

    private fun withLargeSystemText(block: () -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val initial = Settings.System.getString(context.contentResolver, Settings.System.FONT_SCALE)
        val initialScale = context.resources.configuration.fontScale
        // Save the raw setting, not a defaulted float. A previously absent key must remain absent.
        fun shell(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .bufferedReader().use { reader -> check(reader.readText().isBlank()) }
        }
        try {
            shell("settings put system font_scale 2.0")
            rule.waitUntil(10_000) { context.resources.configuration.fontScale == 2f }
            block()
        } finally {
            if (initial == null) {
                // Android prints a deletion count on success.
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("settings delete system font_scale"),
                ).use { it.readBytes() }
            } else {
                require(initial.toFloatOrNull()?.isFinite() == true)
                shell("settings put system font_scale $initial")
            }
            rule.waitUntil(10_000) {
                Settings.System.getString(context.contentResolver, Settings.System.FONT_SCALE) == initial &&
                    context.resources.configuration.fontScale == initialScale
            }
        }
    }

    private fun batch(id: Long) = SigningUiState.AwaitingConfirmation(
        requestId = UUID(0, id), siteHost = "sede.agenciatributaria.gob.es", profileName = "Sede",
        compatibilityStatus = CompatibilityStatus.VERIFIED_E2E, safeDescription = "Firma por lotes",
        format = "CAdES", algorithm = "SHA256withRSA", certificateOwner = "María García",
        requiresLegacySha1Warning = false,
        batchDocumentReview = BatchSigningDocumentReview((1..9).map {
            NormalizedBatchSigningDocument("justificante-de-presentación-$it.pdf", "fixture", BatchSigningFormat.CADES)
        }),
    )
}
