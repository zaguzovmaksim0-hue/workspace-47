package dev.junta.firmamobile

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateClockSnapshot
import dev.junta.firmamobile.ui.CertificateExpirationNotice
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.FirmaValidityDisplay
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.homeExpiryDate
import dev.junta.firmamobile.ui.savedCertificatesSection
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave15PasswordAndCertCardsInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun doubleScalePasswordTogglePreservesInputAndRetention() {
        val reference = StoredCertificateReference(
            Uri.parse("content://documents/fixture"), "fixture.p12", "application/x-pkcs12", 4096, null,
        )
        val submissions = mutableListOf<Pair<String, CertificateUnlockRetention>>()
        withWave14Content({
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                AppRoot(state = CertificateUiState.Locked(reference, null, null), onUnlock = { password, retention ->
                    submissions += String(password) to retention
                    password.fill('\u0000')
                })
            }
        }) { activity ->
            val field = rule.onNodeWithContentDescription(activity.getString(R.string.certificate_password))
            val toggle = rule.onNodeWithTag("certificate-password-visibility")
            val show = activity.getString(R.string.wave15_show_certificate_password)
            val hide = activity.getString(R.string.wave15_hide_certificate_password)
            field.performScrollTo().performTextInput("fixture")
            toggle.performScrollTo().assertIsDisplayed().assertTextContains(show)
            val bounds = toggle.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            toggle.performClick().assertTextContains(hide)
            field.performScrollTo()
            assertEquals("fixture", fieldLayoutText(field))
            toggle.performScrollTo().performClick().assertTextContains(show)
            field.performScrollTo()
            assertFalse(fieldLayoutText(field).contains("fixture"))
            field.performScrollTo().performImeAction()
            rule.runOnIdle { assertTrue(submissions.isEmpty()) }
            val retention = CertificateUnlockRetention.ONE_HOUR
            rule.onNodeWithTag("certificate-retention-${retention.name}")
                .performScrollTo().performClick().assertIsSelected()
            rule.onNodeWithText(activity.getString(R.string.unlock_certificate)).performScrollTo().performClick()
            rule.runOnIdle { assertEquals(listOf("fixture" to retention), submissions) }
        }
    }

    @Test
    fun keyOnlyCardKeepsNeutralDetailsAndBothActionsAtDoubleScale() {
        val entry = StoredCertificateEntry(
            id = "pack2-key", revision = 1, reference = null,
            signingKey = StoredSigningKeyReference(
                version = 1, alias = "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
                level = StoredKeystoreLevel.TEE, certificateSha256 = "a".repeat(64), displayName = OWNER,
            ),
        )
        val switches = mutableListOf<String>()
        val removals = mutableListOf<String>()
        withWave14Content({
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    CompositionLocalProvider(LocalSavedCertificates provides SavedCertificatesActions(
                        state = SavedCertificatesUiState(entries = listOf(entry)),
                        onAdd = {}, onSwitch = { switches += it.id }, onRemove = { removals += it.id },
                    )) {
                        savedCertificatesSection(CertificateUiState.NoCertificate())
                    }
                }
            }
        }) { activity ->
            rule.onNodeWithTag("saved-certificate-pack2-key").assertIsDisplayed()
            rule.onNodeWithText(OWNER, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val hint = activity.getString(R.string.wave11_saved_cert_unavailable_details)
            val hintNode = rule.onNodeWithText(hint, useUnmergedTree = true)
            hintNode.performScrollTo().assertIsDisplayed()
            val layout = hintNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
            val results = mutableListOf<TextLayoutResult>()
            rule.runOnIdle { assertTrue(layout(results)) }
            assertFalse(results.single().hasVisualOverflow)
            val use = activity.getString(R.string.saved_certificate_use_named, OWNER)
            val remove = activity.getString(R.string.saved_certificate_remove_named, OWNER)
            rule.onNodeWithContentDescription(use).performScrollTo().assertIsEnabled().performClick()
            rule.onNodeWithContentDescription(remove).performScrollTo().assertIsEnabled().performClick()
            rule.onNodeWithTag("cancel-key-deletion").performClick()
            rule.runOnIdle {
                assertEquals(listOf(entry.id), switches)
                assertTrue(removals.isEmpty())
            }
        }
    }

    @Test
    fun fixedExpiryCountdownReflowsAndExposesTheRealDays() {
        val clock = CertificateClockSnapshot(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC)
        val summary = CertificateSummary(
            ownerName = OWNER, issuerName = "Fixture CA",
            validFrom = Instant.parse("2025-12-08T12:00:00Z"),
            validUntil = Instant.parse("2026-12-15T12:00:00Z"),
        )
        withWave14Content({
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    FirmaValidityDisplay(summary, clock)
                    CertificateExpirationNotice(summary, clock)
                }
            }
        }) { activity ->
            val days = activity.resources.getQuantityString(R.plurals.certificate_validity_days_left, 7, 7)
            val count = rule.onNodeWithText(days, useUnmergedTree = true)
            val locale = effectiveHomeLocale(activity.resources.configuration)
            val expectedDate = homeExpiryDate(summary.validUntil, clock.zone, locale)
            val date = rule.onNodeWithText(expectedDate, useUnmergedTree = true)
            count.assertExists()
            date.assertExists()
            assertTrue(date.getUnclippedBoundsInRoot().top >= count.getUnclippedBoundsInRoot().bottom)
            rule.onNodeWithContentDescription(days, substring = true).performScrollTo().assertIsDisplayed()
            val warning = activity.resources.getQuantityString(R.plurals.wave12_cert_life_days, 7, 7)
            rule.onNodeWithTag("certificate-expiration-notice").performScrollTo().assertTextContains(warning)
        }
    }

    private fun fieldLayoutText(field: SemanticsNodeInteraction): String {
        val action = field.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        val results = mutableListOf<TextLayoutResult>()
        rule.runOnIdle { assertTrue(action(results)) }
        return results.single().layoutInput.text.text
    }

    private companion object {
        const val OWNER = "Fixture Owner"
    }
}
