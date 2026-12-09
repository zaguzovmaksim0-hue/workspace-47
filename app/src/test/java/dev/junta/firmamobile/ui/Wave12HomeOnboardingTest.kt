package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.KeystoreSigningKeyImporter
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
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
class Wave12HomeOnboardingTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun newUserCanBrowseWithoutPickingAFileAndCanStillChooseToImport() {
        var picks = 0
        var visits = 0
        rule.setContent {
            JuntaFirmaTheme { AppRoot(onSelectCertificate = { picks++ }, onContinue = { visits++ }) }
        }
        listOf(R.string.certificate_copy, R.string.home_onboarding_export, R.string.home_onboarding_browse)
            .forEach { rule.onNodeWithText(label(it)).assertExists() }
        rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(0, picks); assertEquals(1, visits) }
        rule.onNodeWithText(label(R.string.select_certificate)).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, picks); assertEquals(1, visits) }
    }

    @Test
    fun recoveryGivesANextStepInAdditionToTheOriginalReason() {
        rule.setContent {
            JuntaFirmaTheme { AppRoot(CertificateUiState.NoCertificate(CertificateUiError.DOCUMENT_UNAVAILABLE)) }
        }
        rule.onNodeWithText(label(R.string.error_document_unavailable)).assertExists()
        rule.onNodeWithText(label(R.string.home_recovery_reselect_file)).assertExists()
        rule.onNodeWithText(label(R.string.home_onboarding_export)).assertDoesNotExist()
    }

    @Test
    fun helpReactsToKeySelectionAndEveryErrorWithoutRemountingTheHome() {
        val key = StoredCertificateEntry(
            id = "test-key", revision = 1, reference = null,
            signingKey = StoredSigningKeyReference(
                1, KeystoreSigningKeyImporter.ALIAS_PREFIX + "a".repeat(32),
                StoredKeystoreLevel.STRONGBOX, "b".repeat(64), "test-key.p12",
            ),
        )
        val state = mutableStateOf<Pair<Boolean, CertificateUiError?>>(false to null)
        rule.setContent {
            val (hasKey, error) = state.value
            val actions = SavedCertificatesActions(
                state = SavedCertificatesUiState(listOf(key), activeKey = key.takeIf { hasKey }),
                onAdd = {}, onSwitch = {}, onRemove = {},
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                JuntaFirmaTheme { AppRoot(CertificateUiState.NoCertificate(error)) }
            }
        }
        val errors = listOf(null) + CertificateUiError.entries
        val steps = listOf(false, true).flatMap { hasKey -> errors.map { hasKey to it } }.shuffled(Random(1201))
        for ((hasKey, error) in steps) {
            rule.runOnIdle { state.value = hasKey to error }
            val guide = rule.onNodeWithText(label(R.string.home_onboarding_export))
            if (!hasKey && error == null) guide.assertExists() else guide.assertDoesNotExist()
            error?.let { rule.onNodeWithText(label(it.homeRecoveryStep())).assertExists() }
        }
    }

    @Test
    fun anExpiredCertificateNeedsRenewalButAFutureCertificateDoesNot() {
        assertEquals(R.string.home_recovery_renew, CertificateUiError.CERTIFICATE_EXPIRED.homeRecoveryStep())
        assertEquals(R.string.home_recovery_wait, CertificateUiError.CERTIFICATE_NOT_YET_VALID.homeRecoveryStep())
        assertEquals(R.string.home_recovery_password, CertificateUiError.INVALID_PASSWORD.homeRecoveryStep())
        assertEquals(R.string.home_recovery_saved, CertificateUiError.ALREADY_SAVED.homeRecoveryStep())
    }

    private fun label(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
}
