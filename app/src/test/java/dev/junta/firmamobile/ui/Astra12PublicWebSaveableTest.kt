package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class Astra12PublicWebSaveableTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val showing = mutableStateOf(true)
    private val opened = mutableListOf<URI>()
    private val field get() = rule.onNodeWithTag("public-web-address")
    private val confirm get() = rule.onNodeWithTag("public-web-open-confirm")
    private val clear get() = rule.onNodeWithTag("public-web-address-clear", true)

    @Test
    fun rejectedDraftSurvivesRecreationButNotClosingAndOpeningANewDialog() {
        RuntimeEnvironment.setFontScale(2f)
        launchHost().use { scenario ->
            scenario.showDialog()
            val draft = "http://sede.example.es/cita?paso=1"
            field.performScrollTo().performTextReplacement(draft)
            scenario.recreate()
            scenario.showDialog()
            assertDraft(draft)
            val feedback = rule.onNodeWithTag("public-web-destination", true)
            feedback.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            confirm.assertIsNotEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            clear.performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val cancel = RuntimeEnvironment.getApplication().getString(R.string.cancel)
            rule.onNode(hasClickAction() and hasText(cancel)).assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp).performClick()
            field.assertDoesNotExist()
            rule.runOnIdle { showing.value = true }
            assertDraft("")
            feedback.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            confirm.assertIsNotEnabled()
            assertEquals(emptyList<URI>(), opened)
        }
    }

    @Test
    fun seededDraftsRestoreExactlyAndNeverNavigateUntilTheUserSubmits() {
        val random = Random(120206)
        launchHost().use { scenario ->
            scenario.showDialog()
            val samples = (0 until 8).map { index ->
                val scheme = if (index % 2 == 0) "https" else "http"
                "$scheme://sede${random.nextInt(10000)}.example.es/?q=a%2Fb#${random.nextInt(100)}"
            }.shuffled(random)
            for (draft in samples) {
                field.performTextReplacement(draft)
                scenario.recreate()
                scenario.showDialog()
                assertDraft(draft)
                if (draft.startsWith("https:")) confirm.assertIsEnabled() else confirm.assertIsNotEnabled()
                assertEquals(emptyList<URI>(), opened)
            }
            val valid = samples.first { it.startsWith("https:") }
            field.performTextReplacement(valid)
            field.performImeAction()
            assertEquals(listOf(URI(valid)), opened)
        }
    }

    @Test
    fun oversizedHttpsAddressExplainsTheLimitAndRecoversWithoutOpeningAPrefix() {
        val prefix = "https://sede.example.es/"
        val raw = prefix.padEnd(24_000, 'a')
        val guidance = RuntimeEnvironment.getApplication().getString(R.string.catalog_address_too_long)
        launchHost().use { scenario ->
            scenario.showDialog()
            field.performTextReplacement(raw)
            assertDraft(publicWebSavedDraft(raw))
            field.performImeAction()
            confirm.assertIsNotEnabled()
            rule.onNodeWithTag("public-web-address", true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, guidance))
            rule.onNodeWithTag("public-web-destination", true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assert(hasText(guidance))
            assertTrue(opened.isEmpty())

            val expanded = prefix + "ñ".repeat(1_800)
            field.performTextReplacement(expanded)
            assertDraft(expanded)
            rule.onNodeWithTag("public-web-address", true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, guidance))
            field.performImeAction()
            confirm.assertIsNotEnabled()
            assertTrue(opened.isEmpty())
            clear.performScrollTo().performClick()
            assertDraft("")
            field.performTextReplacement(prefix)
            field.performImeAction()
            assertEquals(listOf(URI(prefix)), opened)
        }
    }

    @Test
    fun oversizedPastesCannotBecomeAnAdmittedPrefixOrFillSavedInstanceState() {
        val random = Random(120203)
        val prefix = "https://sede.example.es/"
        repeat(48) {
            val draft = prefix + "a".repeat(random.nextInt(1, 70_000))
            val restored = publicWebSavedDraft(draft)
            assertTrue(restored.length <= 16 * 1024)
            assertEquals(PublicBrowserAddress.parseUserInput(draft), PublicBrowserAddress.parseUserInput(restored))
            if (draft.length <= 16 * 1024) assertEquals(draft, restored)
        }
        val splitPair = "a".repeat(16 * 1024 - 2) + "🚋" + "a".repeat(4)
        assertTrue(publicWebSavedDraft(splitPair).none { it.isSurrogate() })
        val brokenTail = prefix + "\uD83D".repeat(40_000)
        assertNull(PublicBrowserAddress.parseUserInput(publicWebSavedDraft(brokenTail)))
        val manySpaces = " ".repeat(40_000)
        assertEquals("", publicWebSavedDraft(manySpaces))
        assertNull(PublicBrowserAddress.parseUserInput(publicWebSavedDraft(manySpaces + "x")))
    }

    private fun assertDraft(expected: String) =
        assertEquals(expected, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = ComponentName(context, ComponentActivity::class.java)
        shadowOf(context.packageManager).addActivityIfNotPresent(host)
        return ActivityScenario.launch(Intent().setComponent(host))
    }

    private fun ActivityScenario<ComponentActivity>.showDialog() = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                if (showing.value) PublicWebOpenDialog(
                    onOpen = {
                        opened.add(it)
                        showing.value = false
                    },
                    onDismiss = { showing.value = false },
                )
            }
        }
    }
}
