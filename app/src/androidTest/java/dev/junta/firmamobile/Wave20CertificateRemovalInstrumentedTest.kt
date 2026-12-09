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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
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
class Wave20CertificateRemovalInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun bothEntryTypesRequireNamedConfirmationAtDoubleFontScale() {
        val file = StoredCertificateEntry(
            "file", 1, StoredCertificateReference(
                Uri.parse("content://fixture/file"), "Alfa.p12", "application/x-pkcs12", 100, null,
            ),
        )
        val key = StoredCertificateEntry(
            "key", 1, null, StoredSigningKeyReference(
                1, "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
                StoredKeystoreLevel.TEE, "b".repeat(64), "Beta.pfx",
            ),
        )
        val entries = mutableStateOf(listOf(file, key))
        val removed = mutableListOf<String>()
        withWave14Content({
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(entries.value),
                onAdd = {}, onSwitch = {},
                onRemove = { entry ->
                    removed += entry.id
                    entries.value = entries.value.filterNot { it.id == entry.id }
                },
            )
            CompositionLocalProvider(
                LocalSavedCertificates provides actions,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    savedCertificatesSection(CertificateUiState.NoCertificate())
                }
            }
        }) { activity ->
            val expected = mutableListOf<String>()
            for (entry in listOf(file, key)) {
                val name = entry.signingKey?.displayName ?: requireNotNull(entry.reference).displayName
                val warning = activity.getString(if (entry.signingKey == null)
                    R.string.wave20_cert_removal_record_warning else R.string.wave20_cert_removal_key_warning)
                fun open() {
                    rule.onNodeWithContentDescription(activity.getString(R.string.saved_certificate_remove_named, name))
                        .performScrollTo().performClick()
                    rule.onNodeWithTag("certificate-removal-name").performScrollTo().assertTextEquals(name)
                    rule.onNodeWithTag("certificate-removal-warning").performScrollTo().assertTextEquals(warning)
                    rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed().assertIsEnabled()
                    rule.onNodeWithTag("cancel-key-deletion").assertIsDisplayed().assertIsEnabled()
                    rule.runOnIdle { assertEquals(expected, removed) }
                }
                open()
                rule.onNodeWithTag("cancel-key-deletion").performClick()
                rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
                rule.onNodeWithTag("saved-certificate-${entry.id}").assertExists()
                rule.runOnIdle { assertEquals(expected, removed) }
                open()
                rule.onNodeWithTag("confirm-key-deletion").performClick()
                expected += entry.id
                rule.onNodeWithTag("saved-certificate-${entry.id}").assertDoesNotExist()
                rule.runOnIdle { assertEquals(expected, removed) }
            }
        }
    }
}
