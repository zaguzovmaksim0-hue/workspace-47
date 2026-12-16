package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.certtools.CertificateHealthEntry
import dev.junta.firmamobile.ui.shell.FirmaShellSlots
import dev.junta.firmamobile.ui.shell.FirmaTab
import dev.junta.firmamobile.ui.shell.LocalHomeNavigate
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.shell.LocalShellSlots
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w412dp-h915dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class HomeCredentialSheetTest {
    @get:Rule val rule = createComposeRule()

    private val summary = CertificateSummary(
        "Persona de Prueba", "AC de Prueba",
        Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z"),
    )
    private val reference = StoredCertificateReference(
        Uri.parse("content://fixture/home"), "prueba.p12", "application/x-pkcs12", 100, summary,
    )
    private val locked = CertificateUiState.Locked(reference, summary, null)
    private val slots = FirmaShellSlots(certificateHealth = { CertificateHealthEntry(it, compact = true) })

    @Composable
    private fun InShell(width: Int, scale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, scale),
            LocalReduceMotion provides true,
            LocalShellSlots provides slots,
        ) {
            // The physical 412dp capture leaves about 670dp between the fixed header and dock.
            Box(Modifier.width(width.dp).height(664.dp)) { JuntaFirmaTheme { content() } }
        }
    }

    @Test
    fun firstRunShowsIndependentStatusBeforeTheImportInstructionsWithoutScrolling() {
        rule.setContent { InShell(320, 1f) { AppRoot(CertificateUiState.NoCertificate()) } }
        val disclosure = rule.onNodeWithText("Aplicación no oficial para uso personal")
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val instruction = rule.onNodeWithText("Selecciona tu archivo .p12 o .pfx.")
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(disclosure.top >= bounds("home-scroll").top)
        assertTrue(disclosure.bottom <= instruction.top)
        assertTrue(instruction.bottom <= bounds("home-scroll").bottom)
    }

    @Test
    fun credentialOwnsTheStatusAndPublicNavigationFitsBeforeScrolling() {
        rule.setContent { InShell(412, 1f) { AppRoot(locked, onRestoreSavedUnlock = {}) } }
        rule.onNodeWithTag("home-step-Unlock").assertIsSelected()
        val card = bounds("jfm-certificate-card")
        val panel = bounds("home-credential-sheet")
        val status = rule.onNodeWithTag("certificate-validity-status")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .getUnclippedBoundsInRoot()
        assertEquals(panel.left, card.left)
        assertEquals(panel.right, card.right)
        assertTrue(status.top >= card.top && status.bottom <= card.bottom)
        assertTrue(card.bottom <= bounds("v15-card-actions").top)
        assertTrue(bounds("v15-card-actions").bottom <= bounds("home-password-frame").top)
        assertTrue(bounds("home-password-frame").bottom <= bounds("home-restore-access").top)
        assertTrue(bounds("home-restore-access").bottom <= bounds("browse-without-certificate").top)
        assertTrue(bounds("browse-without-certificate").bottom <= bounds("home-scroll").bottom)
    }

    @Test
    fun unlockedCardShowsOneExpiryAndShortcutsOnlyNavigate() {
        val destinations = mutableListOf<FirmaTab>()
        val saved = SavedCertificatesActions(SavedCertificatesUiState(emptyList()), {}, {}, {})
        val navigate: (FirmaTab) -> Unit = { destinations.add(it) }
        rule.setContent {
            InShell(412, 1f) {
                CompositionLocalProvider(LocalHomeNavigate provides navigate, LocalSavedCertificates provides saved) {
                    AppRoot(
                        state = CertificateUiState.Unlocked(reference, summary),
                        onContinue = { destinations.add(FirmaTab.Portals) },
                    )
                }
            }
        }
        val card = bounds("jfm-certificate-card")
        assertEquals(card.width.value / 1.65f, card.height.value, 1f)
        rule.onAllNodesWithText("Caduca el", substring = true, useUnmergedTree = true).assertCountEquals(1)
        val expiry = bounds("home-card-expiry")
        assertTrue(expiry.top >= card.top && expiry.bottom <= card.bottom)
        rule.onNodeWithTag("home-shortcut-documents").performScrollTo().performClick()
        rule.onNodeWithTag("home-shortcut-portals").performScrollTo().performClick()
        rule.onNodeWithTag("shell-saved-certificates").performScrollTo().performClick().assertIsSelected()
        rule.runOnIdle { assertEquals(listOf(FirmaTab.Documents, FirmaTab.Portals), destinations) }
    }

    @Test
    fun unlockFeedbackOnlyFiresForANewVisibleUnlockWithMotionEnabled() {
        val ready = CertificateUiState.Unlocked(reference, summary)
        var state by mutableStateOf<CertificateUiState>(ready)
        var reduce by mutableStateOf(false)
        val events = mutableListOf<HapticFeedbackType>()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                events.add(hapticFeedbackType)
            }
        }
        rule.setContent {
            InShell(320, 2f) {
                CompositionLocalProvider(LocalHapticFeedback provides haptics, LocalReduceMotion provides reduce) {
                    AppRoot(state)
                }
            }
        }
        rule.runOnIdle { assertTrue(events.isEmpty()); state = locked }
        rule.onNodeWithTag("home-password-frame").assertExists()
        rule.runOnIdle { state = ready }
        rule.onNodeWithTag("home-password-frame").assertDoesNotExist()
        rule.onNodeWithTag("home-lock").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf(HapticFeedbackType.Confirm), events); reduce = true }
        rule.runOnIdle { state = locked }
        rule.runOnIdle { state = ready }
        rule.runOnIdle { reduce = false }
        rule.runOnIdle { assertEquals(listOf(HapticFeedbackType.Confirm), events) }
    }

    @Test
    fun passwordAndBothActionsKeepSeparateTargetsAcrossNineViewports() {
        var width by mutableStateOf(412)
        var scale by mutableStateOf(1f)
        rule.setContent { InShell(width, scale) { AppRoot(locked, onRestoreSavedUnlock = {}) } }
        for (w in listOf(320, 360, 412)) for (s in listOf(1f, 1.4f, 2f)) {
            rule.runOnIdle { width = w; scale = s }
            rule.onNodeWithTag("home-password-frame").performScrollTo()
            val field = rule.onNodeWithContentDescription("Contraseña del certificado").getUnclippedBoundsInRoot()
            val eye = bounds("certificate-password-visibility")
            val next = bounds("certificate-password-next")
            val frame = bounds("home-password-frame")
            val targets = listOf(field, eye, next)
            assertTrue("touch targets at $w/$s", targets.all { it.width >= 48.dp && it.height >= 48.dp })
            assertTrue("distinct controls at $w/$s", field.right <= eye.left && eye.right <= next.left)
            assertTrue("inside capsule at $w/$s", field.left >= frame.left && next.right <= frame.right)
            rule.onNodeWithTag("browse-without-certificate").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun choosingPublicAccessOrReviewingDurationNeverConsumesThePassword() {
        val events = mutableListOf<String>()
        rule.setContent {
            InShell(320, 2f) {
                AppRoot(
                    state = locked,
                    onContinue = { events.add("browse") },
                    onRestoreSavedUnlock = { events.add("restore") },
                    onUnlock = { password, retention -> password.fill(Char.MIN_VALUE); events.add(retention.name) },
                )
            }
        }
        rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        rule.onNodeWithTag("home-restore-access").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-password-next").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Contraseña del certificado").performScrollTo().performTextInput("sample")
        rule.onNodeWithTag("certificate-password-visibility").performScrollTo().performClick()
            .assertTextContains("Ocultar contraseña")
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.onNodeWithTag("home-password-frame").assertDoesNotExist()
        rule.onNodeWithText("sample").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("browse", "restore"), events) }
        rule.onNodeWithText("Desbloquear certificado").performScrollTo().performClick()
        val expected = listOf("browse", "restore", CertificateUnlockRetention.FIFTEEN_MINUTES.name)
        rule.runOnIdle { assertEquals(expected, events) }
    }

    @Test
    fun pendingRevocationDoesNotReenableTheLegacyCertificateMenu() {
        var state by mutableStateOf(locked.copy(revocationPending = true))
        rule.setContent { InShell(412, 1f) { AppRoot(state, onRestoreSavedUnlock = {}) } }
        rule.onNodeWithContentDescription("Opciones del certificado").assertDoesNotExist()
        rule.onNodeWithContentDescription("Cambiar de certificado").assertDoesNotExist()
        rule.onNodeWithTag("home-restore-access").assertIsNotEnabled()
        rule.onNodeWithTag("certificate-password-next").assertIsNotEnabled()
        rule.onNodeWithTag("browse-without-certificate").assertHasClickAction()
        rule.runOnIdle { state = locked }
        rule.onNodeWithContentDescription("Opciones del certificado").assertHasClickAction()
        rule.onNodeWithContentDescription("Cambiar de certificado").assertHasClickAction()
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
}
