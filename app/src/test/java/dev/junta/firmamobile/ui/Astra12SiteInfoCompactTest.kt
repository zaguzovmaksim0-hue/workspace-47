package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.R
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra12SiteInfoCompactTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val host = mutableStateOf("sede.administracion.gob.es")
    private val profile = mutableStateOf("Sede electrónica de la Administración")
    private val open = mutableStateOf(true)
    private var succeeds = true
    private val copies = mutableListOf<String>()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun narrowDialogUsesOneScrollableReviewAndAFixedClose() = checkLayout()

    @Test
    @Config(sdk = [36], qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeUsesOneScrollableReviewAndAFixedClose() = checkLayout()

    private fun checkLayout() {
        RuntimeEnvironment.setFontScale(2f)
        val rng = Random(12_301)
        host.value = "sede." + "x".repeat(rng.nextInt(48, 64)) + ".example.es"
        profile.value = "Oficina de atención ciudadana de Andalucía ".repeat(3).trim()
        launchHost().use { scenario ->
            scenario.showInfo()
            val title = app.getString(R.string.browser_site_information)
            val signIn = app.getString(R.string.wave12_portal_info_sign_in)
            rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
            val review = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            assertTrue(review.getUnclippedBoundsInRoot().height > 0.dp)
            val close = rule.onNodeWithTag(CLOSE).assertIsDisplayed().assertHasClickAction()
            val fixed = close.getUnclippedBoundsInRoot()
            assertTrue(fixed.height >= 48.dp && fixed.width >= 48.dp)
            assertTrue(review.getUnclippedBoundsInRoot().bottom <= fixed.top)
            val status = app.getString(R.string.browser_host_and_trust, host.value, TRUST)
            val copyLabel = app.getString(R.string.wave12_portal_info_copy)
            for (label in listOf(title, profile.value, status, signIn, copyLabel)) {
                rule.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                assertTextFits(label)
            }
            val copy = rule.onNodeWithTag(COPY).assertIsDisplayed().assertHasClickAction()
            val bounds = copy.getUnclippedBoundsInRoot()
            assertTrue(bounds.height >= 48.dp && bounds.width >= 48.dp)
            copy.performClick()
            rule.onNodeWithTag(FEEDBACK).performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            assertTextFits(app.getString(R.string.wave21_site_info_copied))
            assertTextFits(app.getString(R.string.close))
            assertEquals(fixed, close.getUnclippedBoundsInRoot())
            close.performClick()
            rule.onNodeWithTag(CLOSE).assertDoesNotExist()
            assertEquals(listOf(host.value), copies)
        }
    }

    @Test fun recreationPreservesOnlyTheCurrentPortalsFeedbackWithoutWritingAgain() {
        val rng = Random(12_113)
        launchHost().use { scenario ->
            scenario.showInfo()
            val feedback = rule.onNodeWithTag(FEEDBACK)
            val cases = listOf(true, false) + List(4) { rng.nextBoolean() }
            cases.forEachIndexed { index, success ->
                succeeds = success
                rule.onNodeWithTag(COPY).performScrollTo().performClick()
                val messageId = if (success) R.string.wave21_site_info_copied else R.string.wave21_site_info_copy_failed
                val message = app.getString(messageId)
                val expected = if (index == 0) message else "$message (${index + 1})"
                feedback.assertTextEquals(expected)
                scenario.recreate()
                scenario.showInfo()
                feedback.assertTextEquals(expected)
                assertEquals(index + 1, copies.size)
            }
            rule.runOnIdle { profile.value = "Otro trámite" }
            feedback.assertTextEquals("")
            rule.onNodeWithTag(COPY).performScrollTo().performClick()
            rule.runOnIdle { host.value = "otros.example.es" }
            feedback.assertTextEquals("")
            rule.onNodeWithTag(COPY).performScrollTo().performClick()
            rule.onNodeWithTag(CLOSE).performClick()
            feedback.assertDoesNotExist()
            rule.runOnIdle { open.value = true }
            feedback.assertTextEquals("")
        }
    }

    private fun assertTextFits(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertFalse(label, layout.hasVisualOverflow)
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        return ActivityScenario.launch(Intent().setComponent(component))
    }

    private fun ActivityScenario<ComponentActivity>.showInfo() = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                if (open.value) {
                    BrowserSiteInformationDialog(profile.value, host.value, TRUST, { _, source, _ ->
                        copies.add(source)
                        succeeds
                    }) { open.value = false }
                }
            }
        }
    }

    private companion object {
        const val CLOSE = "browser-site-information-close"
        const val COPY = "browser-site-information-copy"
        const val FEEDBACK = "browser-site-information-copy-feedback"
        const val TRUST = "Sitio actual"
    }
}
