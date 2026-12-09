package dev.junta.firmamobile.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import dev.junta.firmamobile.testing.createComposeRule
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra12ReminderSettingsCompactTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun failedAndBlockedSettingsHaveOneScrollAndAnAlwaysReachableClose() {
        RuntimeEnvironment.setFontScale(2f)
        val events = mutableListOf<String>()
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(
                    CertificateReminderSettingsUiState(isLoaded = true, blocked = true, failed = true),
                    onToggle = { events += "toggle" },
                    onOpenSettings = { events += "settings" },
                    onRetry = { events += "retry" },
                    onDismiss = { events += "close" },
                )
            }
        }
        assertSingleReview()
        assertTarget("toggle")
        assertTarget("system-settings").performClick()
        assertTarget("retry").performClick()
        assertTextFits()
        assertClose().performClick()
        assertEquals(listOf("settings", "retry", "close"), events)
    }

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeSwitchesStatusWithoutLosingTheScrollOrCloseAction() {
        RuntimeEnvironment.setFontScale(2f)
        val initial = CertificateReminderSettingsUiState(isLoaded = true)
        val state = mutableStateOf(initial)
        rule.setContent {
            JuntaFirmaTheme { certificateReminderSettingsDialog(state.value, {}, {}, {}) }
        }
        val states = listOf(
            initial, initial.copy(enabled = true), initial.copy(isLoaded = false), initial.copy(busy = true),
            initial.copy(busy = true, waitingPermission = true), initial.copy(failed = true),
            initial.copy(blocked = true), initial.copy(blocked = true, failed = true),
        )
        states.shuffled(Random(3704)).forEach { next ->
            rule.runOnIdle { state.value = next }
            assertSingleReview()
            assertTarget("toggle")
            if (next.blocked) assertTarget("system-settings") else tagged("system-settings").assertDoesNotExist()
            if (next.failed) assertTarget("retry") else tagged("retry").assertDoesNotExist()
            if (next.showsSchedule()) tagged("readiness").performScrollTo().assertIsDisplayed()
            assertTextFits()
            assertClose()
        }
    }

    @Test
    @Config(qualifiers = "ca-rES-w320dp-h568dp-mdpi")
    fun recreationRestoresOpenSettingsWithFreshDataButDoesNotReopenAfterClose() {
        RuntimeEnvironment.setFontScale(2f)
        val initial = ReminderSettingsSnapshot(true, false, false, false, ReminderReadiness.NoCertificateMetadata)
        val open = rule.onNodeWithTag("open-certificate-reminder-settings")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.attachSettings(initial)
            open.performClick()
            assertReadiness(R.string.wave18_reminder_no_metadata)
            scenario.recreate()
            scenario.attachSettings(initial.copy(readiness = ReminderReadiness.DuePending))
            assertReadiness(R.string.wave18_reminder_due_pending)
            assertClose().performClick()
            tagged("toggle").assertDoesNotExist()
            scenario.recreate()
            scenario.attachSettings(initial)
            open.assertIsDisplayed()
            tagged("toggle").assertDoesNotExist()
        }
    }

    private fun ActivityScenario<ComponentActivity>.attachSettings(snapshot: ReminderSettingsSnapshot) {
        onActivity { activity ->
            val settings = ReminderSettingsState(load = { snapshot }, persist = { error("Unrequested change") })
            activity.setContentView(ComposeView(activity).apply {
                id = android.R.id.custom
                setContent {
                    JuntaFirmaTheme { certificateReminderSettings(settings) { error("Unrequested settings") } }
                }
            })
        }
    }

    private fun assertReadiness(id: Int) {
        tagged("readiness").performScrollTo().assertIsDisplayed()
            .assertTextEquals(RuntimeEnvironment.getApplication().getString(id))
    }

    private fun tagged(suffix: String) = rule.onNodeWithTag("certificate-reminder-$suffix")

    private fun assertSingleReview() {
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        val review = rule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val close = tagged("close").getUnclippedBoundsInRoot()
        assertTrue("The review must have room above the fixed close action", review.top < review.bottom)
        assertTrue("The review must not overlap Close", review.bottom <= close.top)
        val title = RuntimeEnvironment.getApplication().getString(R.string.certificate_reminder_settings)
        rule.onNodeWithText(title, useUnmergedTree = true)
            .assert(hasAnyAncestor(hasScrollAction())).performScrollTo().assertIsDisplayed()
    }

    private fun assertTarget(suffix: String) = tagged(suffix).performScrollTo().assertIsDisplayed()
        .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

    private fun assertClose() = tagged("close").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        .assertHeightIsAtLeast(48.dp)

    private fun assertTextFits() {
        val text = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true)
        text.fetchSemanticsNodes().indices.forEach { index ->
            val layouts = mutableListOf<TextLayoutResult>()
            text[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse(layout.layoutInput.text.text, layout.hasVisualOverflow)
        }
    }
}
