package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w360dp-h640dp-mdpi")
class Wave17PracticalHelpDialogTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun allCertificateStatesCanReadHelpAndDismissWithoutChangingSession() = exerciseHome()

    @Test
    @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun largeTextPortraitKeepsTopicsAndCloseReachable() = exerciseHome(fontScale = 2f)

    @Test
    @Config(qualifiers = "es-rES-w568dp-h320dp-land-mdpi")
    fun largeTextLandscapeKeepsTopicsAndCloseReachable() = exerciseHome(fontScale = 2f)

    private fun exerciseHome(fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        val summary = CertificateSummary(
            ownerName = "Synthetic owner",
            issuerName = "Synthetic issuer",
            validFrom = Instant.parse("2020-01-01T00:00:00Z"),
            validUntil = Instant.parse("2099-01-01T00:00:00Z"),
        )
        val reference = StoredCertificateReference(
            Uri.parse("content://documents/synthetic"), "synthetic.p12", "application/x-pkcs12", 4096, summary,
        )
        val cases = listOf(
            CertificateUiState.NoCertificate() to R.string.home_status_none,
            CertificateUiState.Locked(reference, summary, null) to R.string.home_status_locked,
            CertificateUiState.Unlocked(reference, summary) to R.string.home_status_ready,
        )
        val state = mutableStateOf<CertificateUiState>(cases.first().first)
        val events = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                JuntaFirmaTheme {
                    AppRoot(
                        state = state.value,
                        onSelectCertificate = { events += "select" },
                        onUnlock = { _, _ -> events += "unlock" },
                        onRestoreSavedUnlock = { events += "restore" },
                        onLock = { events += "lock" },
                        onForget = { events += "forget" },
                        onContinue = { events += "continue" },
                        onLeaveCertificateSurface = { events += "leave" },
                    )
                }
            }
        }
        for ((expected, status) in cases) {
            rule.runOnIdle { state.value = expected }
            openHelp()
            assertTopics()
            rule.onNodeWithTag("wave17-help-close").performClick()
            assertUnchanged(expected, status, state.value, events)
            openHelp()
            rule.runOnIdle { ShadowDialog.getLatestDialog().onBackPressed() }
            assertUnchanged(expected, status, state.value, events)
            rule.onNodeWithTag("open-legal-information").performScrollTo().assertIsDisplayed().assertHasClickAction()
        }
    }

    private fun openHelp() {
        val link = rule.onNodeWithTag("home-practical-help-button").performScrollTo()
        link.assertIsDisplayed().assertHasClickAction()
        val bounds = link.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
        link.performClick()
        rule.onNodeWithTag("wave17-practical-help-dialog").assertIsDisplayed()
    }

    private fun assertTopics() {
        val close = rule.onNodeWithTag("wave17-help-close").assertIsDisplayed().assertHasClickAction()
        val bounds = close.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
        for (topic in listOf("identify", "autofirma", "receipts", "offline")) {
            rule.onNodeWithTag("wave17-help-$topic-title").performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            rule.onNodeWithTag("wave17-help-$topic-body").performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed()
            assertEquals(bounds, close.getUnclippedBoundsInRoot())
        }
        rule.onNodeWithTag("wave17-help-disclaimer").performScrollTo().assertIsDisplayed()
    }

    private fun assertUnchanged(
        expected: CertificateUiState,
        status: Int,
        actual: CertificateUiState,
        events: List<String>,
    ) {
        rule.onNodeWithTag("wave17-practical-help-dialog").assertDoesNotExist()
        rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(status)).assertExists()
        rule.runOnIdle {
            assertSame(expected, actual)
            assertTrue(events.isEmpty())
        }
    }
}
