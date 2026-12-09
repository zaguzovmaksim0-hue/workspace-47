package dev.junta.firmamobile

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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.ui.CertificateUiError
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import dev.junta.firmamobile.ui.savedCertificatesSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave17SavedImportErrorInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun unavailableBackupCanBeChosenAgainAtDoubleFontScale() {
        val currentError = mutableStateOf<CertificateUiError?>(CertificateUiError.DOCUMENT_UNAVAILABLE)
        val reference = StoredCertificateReference(
            Uri.parse("content://fixture/active"), "active.p12", "application/x-pkcs12", 100, null,
        )
        var picks = 0
        withWave14Content({
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(error = currentError.value),
                onAdd = { picks++; currentError.value = CertificateUiError.ALREADY_SAVED },
                onSwitch = { error("Unexpected switch") }, onRemove = { error("Unexpected removal") },
            )
            CompositionLocalProvider(
                LocalSavedCertificates provides actions,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                Column(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                    savedCertificatesSection(CertificateUiState.Locked(reference, null, null))
                }
            }
        }) { activity ->
            val feedback = rule.onNodeWithTag("saved-import-error")
            feedback.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            fun show(id: Int) = rule.onNodeWithText(activity.getString(id), useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            show(R.string.error_document_unavailable)
            show(R.string.home_recovery_reselect_file)
            rule.onNodeWithTag("add-saved-certificate").performScrollTo().assertIsDisplayed().performClick()
            show(R.string.error_already_saved)
            show(R.string.home_recovery_saved)
            rule.onNodeWithText(activity.getString(R.string.error_document_unavailable)).assertDoesNotExist()
            rule.runOnIdle { assertEquals(1, picks); currentError.value = null }
            feedback.assertDoesNotExist()
        }
    }
}
