package dev.junta.firmamobile.ui

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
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
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra13SigningStatusCompactTest {
    @get:Rule val rule = createComposeRule()

    private val id = UUID(13, 6)
    private val random = Random(13_006)
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun signingResultProtectsItsOwnWindowEvenWhenHostIsNotSecure() {
        val state = mutableStateOf<SigningUiState>(SigningUiState.Signing(id))
        rule.setContent { JuntaFirmaTheme { browserSigningStatus(state.value) {} } }
        for (phase in phases()) {
            rule.runOnIdle { state.value = phase }
            rule.runOnIdle {
                val window = checkNotNull(ShadowDialog.getLatestDialog().window)
                assertTrue("Protect the status window for $phase", window.attributes.flags and FLAG_SECURE != 0)
            }
        }
    }

    @Test
    fun narrowScreenKeepsOneAnnouncementAndReadableActionsInEveryLocale() = exerciseStatus()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeKeepsOneAnnouncementAndReadableActionsInEveryLocale() = exerciseStatus()

    private fun exerciseStatus() = withTestFontScale(2f) {
        val language = mutableStateOf("es")
        val state = mutableStateOf<SigningUiState>(SigningUiState.ConnectingSecurely(id))
        var dismissed = 0
        rule.setContent {
            CompositionLocalProvider(LocalResources provides localized(language.value)) {
                JuntaFirmaTheme { browserSigningStatus(state.value) { dismissed++ } }
            }
        }
        val summaryId = rule.onNode(live, true).fetchSemanticsNode().id
        for (locale in listOf("es", "ca", "eu", "gl", "en").shuffled(random)) {
            rule.runOnIdle { language.value = locale }
            val labels = localized(locale)
            for (next in phases()) {
                rule.runOnIdle { state.value = next }
                assertPhase(next, labels, summaryId)
            }
        }
        assertEquals(0, dismissed)
        rule.runOnIdle { state.value = SigningUiState.Completed(id) }
        rule.onNodeWithText(localized(language.value).getString(R.string.close)).performClick()
        assertEquals(1, dismissed)
        rule.runOnIdle { state.value = SigningUiState.Idle }
        rule.onAllNodes(live, true).assertCountEquals(0)
    }

    private fun phases(): List<SigningUiState> = listOf(
        SigningUiState.ConnectingSecurely(id),
        SigningUiState.Signing(id),
        SigningUiState.Completed(id),
        SigningUiState.Failed(id, SigningErrorCode.NETWORK_RESULT_UNCERTAIN),
        SigningUiState.Failed(id, SigningErrorCode.entries.random(random)),
    ).shuffled(random)

    private fun localized(language: String): Resources = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
    ).resources

    private fun assertPhase(state: SigningUiState, labels: Resources, summaryId: Int) {
        val copy = requireNotNull(portalSigningStatusCopy(state))
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        rule.onAllNodes(live, true).assertCountEquals(1)
        val closeText = labels.getString(R.string.close)
        val close = rule.onNodeWithText(closeText)
        val fixedClose = if (copy.terminal) {
            close.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
        } else {
            close.assertDoesNotExist()
            null
        }
        val titleText = labels.getString(copy.title)
        val summaryText = labels.getString(copy.summary)
        val nextStepHeading = labels.getString(R.string.wave20_signing_next_step)
        val nextStepText = labels.getString(copy.nextStep)
        assertNodeTextReadable(
            rule.onNodeWithText(titleText, useUnmergedTree = true).performScrollTo().assertIsDisplayed(),
            titleText, requireBoundedWidth = true, expectedFontScale = 2f,
        )
        val announcement = rule.onNode(live, true).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertTextEquals(summaryText)
        assertEquals(summaryId, announcement.fetchSemanticsNode().id)
        assertNodeTextReadable(announcement, summaryText, requireBoundedWidth = true, expectedFontScale = 2f)

        val progress = rule.onNodeWithTag("signing-status-progress")
        if (!copy.terminal) progress.performScrollTo().assertIsDisplayed() else progress.assertDoesNotExist()
        assertNodeTextReadable(
            rule.onNodeWithText(nextStepHeading, useUnmergedTree = true).performScrollTo().assertIsDisplayed(),
            nextStepHeading, requireBoundedWidth = true, expectedFontScale = 2f,
        )
        val nextStep = rule.onNodeWithTag("signing-status-next-step", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().assertTextEquals(nextStepText)
        assertNodeTextReadable(nextStep, nextStepText, requireBoundedWidth = true, expectedFontScale = 2f)
        fixedClose?.let { assertEquals(it, close.assertIsDisplayed().getUnclippedBoundsInRoot()) }

        if (state is SigningUiState.Failed) {
            val toggle = rule.onNodeWithTag("signing-error-details-toggle")
            toggle.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            toggle.performClick()
            val expandedClose = close.assertIsDisplayed().getUnclippedBoundsInRoot()
            val details = rule.onNodeWithTag("signing-error-details", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            assertNodeTextReadable(details, requireBoundedWidth = true, expectedFontScale = 2f)
            assertEquals(expandedClose, close.assertIsDisplayed().getUnclippedBoundsInRoot())
            assertTrue(rule.onNode(hasScrollAction()).getUnclippedBoundsInRoot().bottom <= expandedClose.top)
            assertTextFits(minNonEmptyNodes = 6)
            toggle.performScrollTo().performClick()
        }
        fixedClose?.let { bounds ->
            assertEquals(bounds, close.assertIsDisplayed().getUnclippedBoundsInRoot())
            assertTrue(rule.onNode(hasScrollAction()).getUnclippedBoundsInRoot().bottom <= bounds.top)
            assertNodeTextReadable(
                rule.onNodeWithText(closeText, useUnmergedTree = true), closeText,
                requireBoundedWidth = true, expectedFontScale = 2f,
            )
        }
        assertTextFits(minNonEmptyNodes = if (copy.terminal) 5 else 4)
    }

    private val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun assertTextFits(minNonEmptyNodes: Int) {
        val text = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val nodes = rule.onAllNodes(text and hasAnyAncestor(isDialog()), true)
        assertAllTextLayoutsReadable(
            nodes = nodes,
            minNonEmptyNodes = minNonEmptyNodes,
            requireBoundedWidth = true,
            expectedFontScale = 2f,
        )
    }
}
