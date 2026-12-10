package dev.junta.firmamobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave38DialogsA11yTest {
    @get:Rule
    val rule = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun text(id: Int): String = app.getString(id)

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun desktopSiteReloadDialogScrollsTitleAndBodyWithReachableActionsInCompactLandscape() {
        val events = mutableListOf<String>()
        withDoubleFont {
            rule.setContent {
                JuntaFirmaTheme {
                    DesktopSiteReloadDialog(
                        onCancel = { events += "cancel" },
                        onConfirm = { events += "confirm" },
                    )
                }
            }
            assertCompactDialog(
                title = text(R.string.wave15_desktop_reload_title),
                body = text(R.string.wave15_desktop_reload_message),
                actions = listOf(text(R.string.browser_action_reload), text(R.string.cancel)),
            )
            rule.onNodeWithText(text(R.string.browser_action_reload)).performClick()
            rule.runOnIdle { assertEquals(listOf("confirm"), events) }
        }
    }

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun interactiveTlsProblemDialogScrollsTitleAndBodyWithReachableActionInCompactLandscape() {
        var dismissed = 0
        withDoubleFont {
            rule.setContent {
                JuntaFirmaTheme {
                    InteractiveTlsProblemDialog(onDismiss = { dismissed++ })
                }
            }
            assertCompactDialog(
                title = text(R.string.interactive_tls_title),
                body = text(R.string.interactive_tls_ended),
                actions = listOf(text(R.string.interactive_tls_close)),
            )
            rule.onNodeWithText(text(R.string.interactive_tls_close)).performClick()
            rule.runOnIdle { assertEquals(1, dismissed) }
        }
    }

    @Test
    fun consentProgressReusesSinglePoliteLiveRegionNodeAcrossPhases() {
        var phase by mutableStateOf(AfirmaConsentPhase.WORKING)
        val token = UUID.randomUUID()
        val details = AfirmaConsentDetails(
            "https://page.synthetic.example",
            "https://store.synthetic.example/storage",
            "sign",
            "CAdES detached",
            "SHA256withRSA",
            12,
            "a".repeat(64),
        )
        rule.setContent {
            JuntaFirmaTheme {
                ConsentProgress(
                    prompt = AfirmaConsentPrompt(token, details, phase, "Certificado de prueba", null),
                    review = false,
                    finished = false,
                    external = false,
                )
            }
        }
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onAllNodes(polite).assertCountEquals(1)
        val workingId = rule.onNode(polite).fetchSemanticsNode().id
        rule.onNodeWithText(text(R.string.native_afirma_working)).assert(polite)

        rule.runOnIdle { phase = AfirmaConsentPhase.SENDING }
        rule.onAllNodes(polite).assertCountEquals(1)
        assertEquals(workingId, rule.onNode(polite).fetchSemanticsNode().id)
        rule.onNodeWithText(text(R.string.native_afirma_sending)).assert(polite)

        rule.runOnIdle { phase = AfirmaConsentPhase.CANCELLING }
        rule.onAllNodes(polite).assertCountEquals(1)
        assertEquals(workingId, rule.onNode(polite).fetchSemanticsNode().id)
        rule.onNodeWithText(text(R.string.native_afirma_cancel_progress), substring = true).assert(polite)
        rule.onNodeWithText(text(R.string.native_afirma_cancel_stop_warning), substring = true).assert(polite)
    }

    @Test
    fun reminderDialogExposesHeadingAndPoliteLiveRegionsForBlockedAndFailedStates() {
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(
                    state = CertificateReminderSettingsUiState(
                        isLoaded = true,
                        blocked = true,
                        failed = true,
                    ),
                    onToggle = {},
                    onOpenSettings = {},
                    onDismiss = {},
                )
            }
        }
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onNodeWithText(text(R.string.certificate_reminder_settings))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText(text(R.string.certificate_reminder_blocked)).assert(polite)
        rule.onNodeWithText(text(R.string.certificate_reminder_save_failed)).assert(polite)
    }

    @Test
    fun browserCertificateStripAppliesEllipsisOnSingleLineTitle() {
        withDoubleFont {
            rule.setContent {
                JuntaFirmaTheme {
                    BrowserCertificateStrip(certificateOwner = "Persona de Prueba", certificateAvailable = true)
                }
            }
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(text(R.string.browser_certificate_active))
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            assertEquals(1, layout.layoutInput.maxLines)
            assertEquals(TextOverflow.Ellipsis, layout.layoutInput.overflow)
        }
    }

    private fun assertCompactDialog(title: String, body: String, actions: List<String>) {
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        val review = rule.onNode(hasScrollAction())
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onAllNodes(heading, useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText(title, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .assert(hasAnyAncestor(hasScrollAction()))
            .assert(hasAnyAncestor(heading))
        val reviewBounds = review.getUnclippedBoundsInRoot()
        assertTrue(reviewBounds.height > 0.dp)
        review.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        rule.waitForIdle()
        val bodyBounds = rule.onNodeWithText(body, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(bodyBounds.bottom <= reviewBounds.bottom + 1.dp)
        for (label in actions) {
            val bounds = rule.onNodeWithText(label)
                .assertIsDisplayed()
                .assertHasClickAction()
                .getUnclippedBoundsInRoot()
            assertTrue(label, bounds.width >= 48.dp && bounds.height >= 48.dp)
        }
    }

    private fun withDoubleFont(block: () -> Unit) {
        val previous = app.resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(2f)
        try {
            block()
        } finally {
            RuntimeEnvironment.setFontScale(previous)
        }
    }
}
