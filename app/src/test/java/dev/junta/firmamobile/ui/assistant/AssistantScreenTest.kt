package dev.junta.firmamobile.ui.assistant

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Locale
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-w320dp-h600dp-port", sdk = [35])
class AssistantScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test fun localizedQuickPickLabelsFindTheSameTasksAsTheirFullNames() {
        val app = RuntimeEnvironment.getApplication()
        for (language in listOf("es", "en", "ca", "eu", "gl")) {
            val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            })
            val index = AssistantSearchIndex(AssistantToolRegistry.tools) { context.getString(it) }
            for ((id, label) in assistantShortcuts) {
                val title = context.getString(shortcutTitle(label))
                assertEquals("$language: $title", id, index.find(title).first().id)
            }
        }
    }

    @Test fun examplesGoToRealTasksWithoutOpeningAPortalAndEveryTopicShowsExamples() {
        rule.setContent { JuntaFirmaTheme { AssistantScreen(onOpenPortal = { error("unexpected portal") }) } }
        for (example in listOf("Nómina ·", "Alquiler ·", "Calendario ·", "TIE ·", "Multas ·")) {
            rule.onNodeWithText(example, substring = true, useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
        }
        for (id in listOf("nominacheck", "parocalc", "alquilerlau", "padronkit")) {
            click("example-" + id)
            rule.onNodeWithTag("assistant-next").assertExists()
            click("close")
        }
    }

    @Test fun salaryStepsRetainAnswersOnBackButRecentReopensAnEmptyFormAboveQuickPicks() {
        rule.setContent { JuntaFirmaTheme { AssistantScreen(onOpenPortal = { error("unexpected portal") }) } }
        val month = rule.onNodeWithTag("assistant-input-" + R.string.va_month)
        click("example-nominacheck")
        month.performScrollTo().performTextInput("11")
        rule.onNodeWithTag("assistant-input-" + R.string.va_group).performScrollTo().performTextInput("2")
        click("next")
        rule.onNodeWithText("Paso 2").performScrollTo().assertIsDisplayed()
        month.assertDoesNotExist()
        click("previous")
        month.assertTextContains("11")
        click("close")
        val recent = rule.onNodeWithTag("assistant-nominacheck").getUnclippedBoundsInRoot()
        val quick = rule.onNodeWithTag("assistant-example-nominacheck").getUnclippedBoundsInRoot()
        assertTrue(recent.bottom <= quick.top)
        click("nominacheck")
        month.assertTextContains("")
        rule.onNodeWithTag("assistant-next").assertIsNotEnabled()
    }

    @Test fun searchCalculateAndOpenOnlyTheFixedPortalWithoutSendingEntries() {
        val portals = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme { AssistantScreen(onOpenPortal = { portals.add(it) }) }
            }
        }
        rule.onNodeWithTag("assistant-parocalc").assertDoesNotExist()
        rule.onNodeWithTag("assistant-search").performTextInput("paro")
        click("parocalc")
        rule.onNodeWithTag("assistant-next").assertIsNotEnabled()
        rule.onNodeWithTag("assistant-input-" + R.string.va_unused).performScrollTo().performTextInput("360")
        click("next")
        rule.waitUntil(15_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("assistant-result")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("120").performScrollTo().assertIsDisplayed()
        assertTrue(portals.isEmpty())
        click("portal")
        rule.runOnIdle { assertEquals(listOf("age-sepe-sede-directa"), portals) }
        click("parocalc")
        rule.onNodeWithTag("assistant-next").assertIsNotEnabled()
        click("close")
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("assistant-" + tag).performScrollTo().assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).performClick()
    }
}
