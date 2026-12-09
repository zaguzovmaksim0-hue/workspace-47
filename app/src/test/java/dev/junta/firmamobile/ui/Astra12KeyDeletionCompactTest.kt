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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra12KeyDeletionCompactTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val show = mutableStateOf(true)
    private val events = mutableListOf<String>()
    private val name = mutableStateOf("María de la Peña y Muñoz ".repeat(12).trim())

    @Test fun narrowDialogKeepsActionsVisibleAndReviewInOneScroll() = exerciseLayout()

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land")
    fun shortLandscapeKeepsActionsVisibleAndReviewInOneScroll() = exerciseLayout()

    @Test fun recreatingAnOpenOrConsumedPromptNeverConfirmsOrRearmsIt() {
        RuntimeEnvironment.setFontScale(2f)
        launch().use { scenario ->
            scenario.present()
            rule.onNodeWithTag("certificate-removal-warning").performScrollTo()
            val scroll = rule.onNode(hasScrollAction(), useUnmergedTree = true)
            fun offset() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            val reviewedOffset = offset()
            assertTrue(reviewedOffset > 0f)
            scenario.recreate()
            scenario.present()
            assertEquals(reviewedOffset, offset(), 1f)
            rule.onNodeWithTag(CONFIRM).assertIsEnabled()
            rule.runOnIdle { assertTrue(events.isEmpty()) }

            val confirm = callback(CONFIRM)
            val cancel = callback(CANCEL)
            rule.runOnIdle { confirm(); cancel(); confirm() }
            rule.onNodeWithTag(CONFIRM).assertIsNotEnabled()

            // A refreshed label does not rearm the same removal request.
            rule.runOnIdle { name.value = "Nombre actualizado" }
            rule.onNodeWithTag(CONFIRM).assertIsNotEnabled()
            // Simulate a slow owner still showing the same request after the confirm callback.
            scenario.recreate()
            scenario.present()
            rule.onNodeWithTag(CONFIRM).assertIsNotEnabled()
            rule.onNodeWithTag(CANCEL).assertIsNotEnabled()
            rule.runOnIdle { assertEquals(listOf(CONFIRM), events) }

            rule.runOnIdle { show.value = false }
            rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
            rule.runOnIdle { show.value = true }
            rule.onNodeWithTag(CONFIRM).assertIsEnabled()
            val nextCancel = callback(CANCEL)
            rule.runOnIdle { nextCancel(); assertEquals(listOf(CONFIRM, CANCEL), events) }
        }
    }

    @Test fun seededTerminalActionsOnlyDeliverTheFirstChoiceForEachOpening() {
        val random = Random(37_1205)
        val expected = mutableListOf<String>()
        launch().use { scenario ->
            scenario.present()
            repeat(20) {
                val choices = mapOf(CONFIRM to callback(CONFIRM), CANCEL to callback(CANCEL))
                val order = List(random.nextInt(2, 9)) { choices.keys.random(random) }
                expected += order.first()
                rule.runOnIdle {
                    order.forEach { choices.getValue(it)() }
                    assertEquals(expected, events)
                    show.value = false
                }
                rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
                rule.runOnIdle { show.value = true }
            }
        }
    }

    private fun exerciseLayout() {
        RuntimeEnvironment.setFontScale(2f)
        launch().use { scenario ->
            scenario.present()
            rule.onAllNodes(hasScrollAction(), useUnmergedTree = true).assertCountEquals(1)
            val scroll = rule.onNode(hasScrollAction(), useUnmergedTree = true)
            rule.onNodeWithTag("certificate-removal-name").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("certificate-removal-warning").performScrollTo().assertIsDisplayed()
            assertTrue(scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
            val buttons = listOf(CONFIRM, CANCEL).map {
                val node = rule.onNodeWithTag(it).assertIsDisplayed().assertIsEnabled().assertHasClickAction()
                    .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
                assertEquals(node.size.height.toFloat(), node.boundsInRoot.height, 1f)
                node.boundsInRoot
            }
            assertTrue(buttons.first().bottom <= buttons.last().top)
            val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true)
            val count = texts.fetchSemanticsNodes().size
            assertTrue(count >= 5)
            repeat(count) { index ->
                val layouts = mutableListOf<TextLayoutResult>()
                texts[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                assertFalse(layouts.single().hasVisualOverflow)
            }
        }
    }

    private fun launch(): ActivityScenario<ComponentActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = ComponentName(context, ComponentActivity::class.java)
        shadowOf(context.packageManager).addActivityIfNotPresent(host)
        return ActivityScenario.launch(Intent().setComponent(host))
    }

    private fun ActivityScenario<ComponentActivity>.present() = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                if (show.value) {
                    savedCertificateKeyDeletionDialog({ events += CONFIRM }, { events += CANCEL }, name.value)
                }
            }
        }
    }

    private fun callback(tag: String): () -> Boolean =
        requireNotNull(rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

    private companion object {
        const val CONFIRM = "confirm-key-deletion"
        const val CANCEL = "cancel-key-deletion"
    }
}
