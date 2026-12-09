package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
class Astra13ClearScopeSaveableTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val show = mutableStateOf(true)
    private val mode = mutableStateOf(BrowserClearScopeMode.CURRENT_SITE)
    private val host = mutableStateOf("sede.administracion.gob.es")
    private val options = mutableStateOf(BrowserClearScopeOptions())
    private val events = mutableListOf<String>()

    @Test fun recreationRestoresTheReviewWithoutClearingOrRearmingAnAlreadyConsumedChoice() {
        RuntimeEnvironment.setFontScale(2f)
        launchHost().use { scenario ->
            scenario.present()
            node("cancel").performScrollTo().assertIsDisplayed()
            val offset = scrollPosition()
            assertTrue(offset > 0f)
            scenario.recreate()
            scenario.present()
            assertEquals(offset, scrollPosition(), 1f)
            node("confirm").assertIsEnabled().performScrollTo().performClick()
            node("cancel").assertIsNotEnabled()
            scenario.recreate()
            scenario.present()
            node("confirm").assertIsNotEnabled()
            node("cancel").assertIsNotEnabled()
            assertEquals(listOf("confirm"), events)

            rule.runOnIdle { show.value = false }
            node("dialog").assertDoesNotExist()
            rule.runOnIdle { show.value = true }
            node("confirm").assertIsEnabled()
            assertEquals(0f, scrollPosition(), 1f)
        }
    }

    @Test fun seededScopeAndOptionChangesStartAtTheTopWithoutClearing() {
        RuntimeEnvironment.setFontScale(2f)
        val rng = Random(1301)
        launchHost().use { scenario ->
            scenario.present()
            val changes = (listOf(0, 1, 2, 3) + List(12) { rng.nextInt(4) }).shuffled(rng)
            for (change in changes) {
                node("cancel").performScrollTo()
                rule.runOnIdle {
                    when (change) {
                        0 -> mode.value = BrowserClearScopeMode.entries.filterNot { it == mode.value }.random(rng)
                        1 -> if (mode.value == BrowserClearScopeMode.ALL_DATA) {
                            mode.value = BrowserClearScopeMode.CURRENT_SITE
                        } else {
                            host.value = "sede${rng.nextInt(100_000)}.example.es"
                        }
                        2 -> options.value = options.value.copy(currentOriginOnly = !options.value.currentOriginOnly)
                        else -> options.value = options.value.copy(
                            consequenceOverride = if (options.value.consequenceOverride == null) {
                                R.string.wave18_clear_scope_shared
                            } else null,
                        )
                    }
                }
                node("confirm").assertIsEnabled()
                assertEquals(0f, scrollPosition(), 1f)
                assertTrue(events.isEmpty())
            }
        }
    }

    @Test fun originOnlyReviewKeepsItsChoiceAtDefaultPortButResetsOnADifferentPort() {
        options.value = BrowserClearScopeOptions(currentOriginOnly = true)
        mode.value = BrowserClearScopeMode.SESSION
        launchHost().use { scenario ->
            scenario.present()
            node("cancel").performScrollTo().performClick()
            rule.runOnIdle { host.value += ":443" }
            node("confirm").assertIsNotEnabled()
            rule.runOnIdle { host.value = host.value.substringBefore(':') + ":8443" }
            node("confirm").assertIsEnabled()
            assertEquals(0f, scrollPosition(), 1f)
            assertEquals(listOf("cancel"), events)
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w412dp-h915dp-mdpi")
    fun regularViewportHasOneHeadingSemanticsNodeAndVisibleActions() {
        launchHost().use { scenario ->
            scenario.present()
            val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
            rule.onAllNodes(heading, true).assertCountEquals(1)
            node("title").assert(heading)
            node("confirm").assertIsDisplayed()
            node("cancel").assertIsDisplayed()
        }
    }

    @Test fun narrowScreenHasOneReviewWithReadableTextAndBothActions() = assertCompactLayout()

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeHasOneReviewWithReadableTextAndBothActions() = assertCompactLayout()

    private fun assertCompactLayout() {
        RuntimeEnvironment.setFontScale(2f)
        host.value = "sede." + "a".repeat(61) + ".administracion.gob.es"
        launchHost().use { scenario ->
            scenario.present()
            for (scope in BrowserClearScopeMode.entries) {
                rule.runOnIdle { mode.value = scope }
                rule.onAllNodes(hasScrollAction(), true).assertCountEquals(1)
                node("title").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                for (suffix in listOf("title", "target", "consequence", "confirm", "cancel")) {
                    val part = node(suffix).assert(hasAnyAncestor(hasTestTag("browser-clear-scope-scroll")))
                    part.performScrollTo().assertIsDisplayed()
                    if (suffix == "confirm" || suffix == "cancel") {
                        part.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                    }
                }
                val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true)
                val count = texts.fetchSemanticsNodes().size
                assertTrue(count >= 5)
                repeat(count) { index ->
                    val result = mutableListOf<TextLayoutResult>()
                    texts[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(result)) }
                    assertFalse(result.single().layoutInput.text.text, result.single().hasVisualOverflow)
                }
            }
        }
    }

    private fun node(suffix: String) = rule.onNodeWithTag("browser-clear-scope-$suffix")

    private fun scrollPosition() = node("scroll").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        return ActivityScenario.launch(Intent().setComponent(component))
    }

    private fun ActivityScenario<ComponentActivity>.present() = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                if (show.value) BrowserClearScopeDialog(
                    mode.value, "https://${host.value}/expedientes", { events += "cancel" }, { events += "confirm" },
                    options.value,
                )
            }
        }
    }
}
