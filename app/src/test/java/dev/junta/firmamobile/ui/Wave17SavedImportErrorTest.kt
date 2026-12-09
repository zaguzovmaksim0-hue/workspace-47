package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave17SavedImportErrorTest {
    @get:Rule val rule = createComposeRule()

    private val mapped = mapOf(
        CertificateUiError.DOCUMENT_UNAVAILABLE to
            (R.string.error_document_unavailable to R.string.home_recovery_reselect_file),
        CertificateUiError.UNSUPPORTED_FILE to
            (R.string.wave17_saved_import_unsupported to R.string.home_recovery_export),
        CertificateUiError.FILE_TOO_LARGE to
            (R.string.error_file_too_large to R.string.wave17_saved_import_size_step),
        CertificateUiError.PERMISSION_DENIED to
            (R.string.error_permission_denied to R.string.wave17_saved_import_permission_step),
        CertificateUiError.STORAGE_FAILURE to
            (R.string.error_storage to R.string.home_recovery_storage),
        CertificateUiError.CATALOG_FULL to
            (R.string.error_catalog_full to R.string.home_recovery_saved),
        CertificateUiError.ALREADY_SAVED to
            (R.string.error_already_saved to R.string.home_recovery_saved),
    )
    private val fallback = R.string.saved_certificate_error to R.string.wave17_saved_import_other_step

    @Test
    fun everyErrorHasAnHonestReasonAndAction() {
        assertEquals(7, mapped.values.map { it.first }.toSet().size)
        CertificateUiError.entries.forEach { error ->
            val expected = mapped[error] ?: fallback
            assertEquals(error.name, expected, error.savedImportFeedback())
            assertTrue(label(expected.first).isNotBlank())
            assertTrue(label(expected.second).isNotBlank())
            assertFalse(label(expected.first) == label(expected.second))
        }
    }

    // Text layout assertions need actual Android font metrics and line breaking.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun errorsReflowAndAnnounceAtDoubleFontScaleAndChooseAnotherStillWorks() {
        val selectedError = mutableStateOf<CertificateUiError?>(null)
        var picks = 0
        val reference = StoredCertificateReference(
            Uri.parse("content://documents/active"), "active.p12", "application/x-pkcs12", 100, null,
        )
        rule.setContent {
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(error = selectedError.value),
                onAdd = { picks++ }, onSwitch = { error("Unexpected switch") },
                onRemove = { error("Unexpected removal") },
            )
            CompositionLocalProvider(
                LocalSavedCertificates provides actions,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        savedCertificatesSection(CertificateUiState.Locked(reference, null, null))
                    }
                }
            }
        }
        val feedback = rule.onNodeWithTag("saved-import-error")
        feedback.assertDoesNotExist()
        val order = CertificateUiError.entries.shuffled(Random(1701))
        order.forEach { current ->
            rule.runOnIdle { selectedError.value = current }
            feedback.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val (reason, step) = mapped[current] ?: fallback
            assertTextFits(reason)
            assertTextFits(step)
            val reasonBounds = rule.onNodeWithText(label(reason), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val stepBounds = rule.onNodeWithText(label(step), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(stepBounds.top >= reasonBounds.bottom)
            rule.onNodeWithTag("add-saved-certificate").performScrollTo().assertIsDisplayed().performClick()
        }
        rule.runOnIdle { assertEquals(order.size, picks); selectedError.value = null }
        feedback.assertDoesNotExist()
    }

    private fun assertTextFits(id: Int) {
        val node = rule.onNodeWithText(label(id), useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue(results.isNotEmpty())
        assertTrue("Clipped: ${label(id)}", results.none { it.hasVisualOverflow })
        results.forEach { layout ->
            assertEquals(label(id).length, layout.getLineEnd(layout.lineCount - 1))
        }
    }

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)
}
