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
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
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
import org.junit.Assert.assertFalse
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

    private fun exerciseStatus() {
        val original = app.resources.configuration.fontScale
        val language = mutableStateOf("es")
        val state = mutableStateOf<SigningUiState>(SigningUiState.ConnectingSecurely(id))
        var dismissed = 0
        RuntimeEnvironment.setFontScale(2f)
        try {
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
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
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
        rule.onAllNodes(live, true).assertCountEquals(1)
        val announcement = rule.onNode(live, true).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertTextEquals(labels.getString(copy.summary))
        assertEquals(summaryId, announcement.fetchSemanticsNode().id)
        val close = rule.onNodeWithText(labels.getString(R.string.close))
        val progress = rule.onNodeWithTag("signing-status-progress")
        if (state is SigningUiState.Completed || state is SigningUiState.Failed) {
            progress.assertDoesNotExist()
            close.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        } else {
            close.assertDoesNotExist()
            progress.performScrollTo().assertIsDisplayed()
        }
        if (state is SigningUiState.Failed) {
            val toggle = rule.onNodeWithTag("signing-error-details-toggle")
            toggle.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            toggle.performClick()
            rule.onNodeWithTag("signing-error-details").performScrollTo().assertIsDisplayed()
            assertTextFits()
            toggle.performScrollTo().performClick()
        }
        assertTextFits()
    }

    private val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun assertTextFits() {
        val text = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val nodes = rule.onAllNodes(text and hasAnyAncestor(isDialog()), true).fetchSemanticsNodes()
        assertTrue(nodes.size >= 4)
        rule.runOnIdle {
            for (node in nodes) {
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                for (layout in layouts) {
                    val label = layout.layoutInput.text.text
                    assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                    assertFalse("Overflow: $label", layout.hasVisualOverflow)
                    assertEquals(label, label.length, layout.getLineEnd(layout.lineCount - 1))
                }
            }
        }
    }
}
