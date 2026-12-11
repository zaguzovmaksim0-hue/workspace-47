package dev.junta.firmamobile

import android.app.LocaleManager
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.PublicWebOpenDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublicWebOpenInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun dialogRejectsUnsafeInputAndPreservesTheAcceptedRequestAddress() {
        var selected: URI? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { PublicWebOpenDialog({ selected = it }, {}) } }
            rule.onNodeWithTag("public-web-open-confirm").assertIsNotEnabled()
            for (input in listOf("http://public.example", "https://user@public.example", "https://127.0.0.1/")) {
                rule.onNodeWithTag("public-web-address").performTextReplacement(input)
                rule.onNodeWithTag("public-web-open-confirm").assertIsNotEnabled()
                rule.runOnIdle { assertNull(selected) }
            }
            val address = "https://unlisted.synthetic.example/form?state=a%2Fb#section"
            rule.onNodeWithTag("public-web-address").performTextReplacement(address)
            rule.onNodeWithTag("public-web-open-confirm").assertIsEnabled().performClick()
            rule.runOnIdle { assertEquals(address, selected!!.toASCIIString()) }
        }
    }

    // Independent locales give AndroidJUnitRunner five shardable units. A failure in
    // one language can no longer prevent the remaining languages from being exercised.
    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun rejectAndRecoverAt320DpInSpanish() = exerciseAt320Dp("es")

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun rejectAndRecoverAt320DpInEnglish() = exerciseAt320Dp("en")

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun rejectAndRecoverAt320DpInCatalan() = exerciseAt320Dp("ca")

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun rejectAndRecoverAt320DpInBasque() = exerciseAt320Dp("eu")

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun rejectAndRecoverAt320DpInGalician() = exerciseAt320Dp("gl")

    private fun exerciseAt320Dp(locale: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val manager = checkNotNull(context.getSystemService(LocaleManager::class.java))
        val originalLocales = manager.applicationLocales
        val originalScale = shell("settings --user current get system font_scale").trim()
        val originalConfigurationScale = context.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size")
        val originalDensity = overrideValue("wm density", "Override density")
        require(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (scale in listOf(1f, 2f)) {
                shell("settings --user current put system font_scale $scale")
                assertEquals(scale, shell("settings --user current get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = 25_000) {
                    val configuration = context.resources.configuration
                    configuration.fontScale == scale && configuration.screenWidthDp == 320
                }
                val requested = LocaleList.forLanguageTags(locale)
                manager.applicationLocales = requested
                assertEquals(requested, manager.applicationLocales)
                rule.waitUntil(timeoutMillis = 25_000) {
                    context.resources.configuration.locales[0].language == locale
                }
                exerciseFeedback(locale, scale, viaIme = true)
                exerciseFeedback(locale, scale, viaIme = false)
            }
        } finally {
            try {
                manager.applicationLocales = originalLocales
                assertEquals(originalLocales, manager.applicationLocales)
            } finally {
                try {
                    val restore = if (originalScale == "null") "delete system font_scale"
                        else "put system font_scale $originalScale"
                    shell("settings --user current $restore")
                    assertEquals(originalScale, shell("settings --user current get system font_scale").trim())
                } finally {
                    try {
                        shell("wm size ${originalSize ?: "reset"}")
                    } finally {
                        shell("wm density ${originalDensity ?: "reset"}")
                    }
                }
            }
            assertEquals(originalSize, overrideValue("wm size", "Override size"))
            assertEquals(originalDensity, overrideValue("wm density", "Override density"))
            rule.waitUntil(timeoutMillis = 25_000) {
                context.resources.configuration.fontScale == originalConfigurationScale
            }
        }
    }

    private fun exerciseFeedback(locale: String, scale: Float, viaIme: Boolean) {
        val opened = mutableListOf<URI>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var prompt: String
            lateinit var guidance: String
            lateinit var destination: String
            scenario.onActivity { activity ->
                val configuration = activity.resources.configuration
                assertEquals(locale, configuration.locales[0].language)
                assertEquals(scale, configuration.fontScale, 0f)
                assertEquals(320, configuration.screenWidthDp)
                prompt = activity.getString(R.string.wave12_handoff_web_prompt)
                guidance = activity.getString(R.string.wave33_public_address_error)
                destination = activity.getString(R.string.wave12_handoff_web_destination, "unlisted.synthetic.example")
                activity.setContent {
                    JuntaFirmaTheme {
                        Box(Modifier.width(320.dp).height(720.dp)) {
                            PublicWebOpenDialog({ opened += it }, {})
                        }
                    }
                }
            }
            val field = rule.onNodeWithTag("public-web-address")
            val confirm = rule.onNodeWithTag("public-web-open-confirm")
            val clear = rule.onNodeWithTag("public-web-address-clear", useUnmergedTree = true)
            assertFeedback(prompt, rejected = false)
            confirm.assertIsNotEnabled()
            clear.assertDoesNotExist()
            field.performScrollTo().performTextReplacement("   ")
            assertFeedback(prompt, rejected = false)
            field.performImeAction()
            confirm.assertIsNotEnabled()
            for (input in listOf(
                "not a URL?secret=malformed",
                "http://public.example/form?secret=plain",
                "https://127.0.0.1/?secret=private",
                "https://user@public.example",
            )) {
                field.performScrollTo().performTextReplacement(input)
                assertFeedback(guidance, rejected = true)
                confirm.assertIsNotEnabled()
                field.performImeAction()
                rule.runOnIdle { assertTrue(opened.isEmpty()) }
            }
            clear.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            clear.assertDoesNotExist()
            assertFeedback(prompt, rejected = false)
            confirm.assertIsNotEnabled()

            // Recover without clearing first; the preview must contain the host only.
            field.performScrollTo().performTextReplacement("http://public.example")
            assertFeedback(guidance, rejected = true)
            val accepted = "https://unlisted.synthetic.example/form?state=a%2Fb#section"
            field.performScrollTo().performTextReplacement(accepted)
            assertFeedback(destination, rejected = false)
            confirm.assertIsEnabled()
            val staleTap = checkNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            val staleIme = checkNotNull(field.fetchSemanticsNode().config[SemanticsActions.OnImeAction].action)
            if (viaIme) {
                field.performScrollTo()
                field.performImeAction()
            } else {
                confirm.assertIsDisplayed().performClick()
            }
            confirm.assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(listOf(URI(accepted)), opened)
                staleTap()
                staleIme()
                assertEquals(listOf(URI(accepted)), opened)
            }
        }
    }

    private fun assertFeedback(expected: String, rejected: Boolean) {
        val field = rule.onNodeWithTag("public-web-address", useUnmergedTree = true)
        val feedback = rule.onNodeWithTag("public-web-destination", useUnmergedTree = true)
        if (rejected) {
            field.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, expected))
            feedback.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        } else {
            field.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
            feedback.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        }
        feedback.performScrollTo().assertIsDisplayed().assertTextEquals(expected)
        val layouts = mutableListOf<TextLayoutResult>()
        feedback.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertTrue(layouts.isNotEmpty())
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        for (layout in layouts) {
            assertTrue("Missing lines: $expected", layout.lineCount > 0)
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertFalse("Ellipsized feedback: $expected", layout.isLineEllipsized(line))
                assertTrue("Clipped left: $expected", layout.getLineLeft(line) >= -1f)
                assertTrue("Clipped right: $expected", layout.getLineRight(line) <= layout.size.width + 1f)
                assertTrue("Clipped top: $expected", layout.getLineTop(line) >= -1f)
                assertTrue("Clipped bottom: $expected", layout.getLineBottom(line) <= layout.size.height + 1f)
            }
        }
    }

    private fun overrideValue(command: String, prefix: String): String? =
        shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    @Test fun theActualCatalogCanOpenAnUnlistedAddressWithoutSelectingACertificate() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
var activityContext: android.content.Context? = null
scenario.onActivity { activityContext = it }
val strings = checkNotNull(activityContext).resources
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.onAllNodes(androidx.compose.ui.test.hasText(strings.getString(R.string.browse_without_certificate))).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(strings.getString(R.string.browse_without_certificate)).performScrollTo().performClick()
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("public-web-address"))
            rule.onNodeWithTag("public-web-address").performTextReplacement("https://unlisted.synthetic.example/form")
            rule.onNodeWithTag("public-web-open-confirm").assertIsEnabled().performClick()
            rule.onNodeWithTag("public-browsing-notice").assertDoesNotExist()
            rule.onNodeWithContentDescription(strings.getString(R.string.browser_action_more)).performClick()
            rule.onNodeWithText(strings.getString(R.string.browser_site_information)).performClick()
            rule.onNodeWithTag("public-browsing-notice").assertIsDisplayed()
            rule.onNodeWithTag("browser-site-information-close").performClick()
            rule.onNodeWithTag("public-web-open-dialog").assertDoesNotExist()
            rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
            rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
        }
    }
}
