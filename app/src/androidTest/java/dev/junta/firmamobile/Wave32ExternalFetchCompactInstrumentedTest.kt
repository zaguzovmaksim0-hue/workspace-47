package dev.junta.firmamobile

import android.app.LocaleManager
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
import dev.junta.firmamobile.ui.ExternalAfirmaFetchDialog
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real API 36 dialog and nonlinear system font scaling; no network or signing operations. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave32ExternalFetchCompactInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun reviewLoadingErrorAndCancelAt320DpAcrossLocales() {
        val localeManager = checkNotNull(instrumentation.targetContext.getSystemService(LocaleManager::class.java))
        val originalLocales = localeManager.applicationLocales
        val original = shell("settings get system font_scale").trim()
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    val config = instrumentation.targetContext.resources.configuration
                    config.fontScale == scale && config.screenWidthDp == 320
                }
                for (language in listOf("es", "en", "ca", "eu", "gl")) {
                    localeManager.applicationLocales = LocaleList.forLanguageTags(language)
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        instrumentation.targetContext.resources.configuration.locales[0].language == language
                    }
                    exercise(language, scale)
                }
            }
        } finally {
            try {
                shell(if (original == "null") "settings delete system font_scale"
                    else "settings put system font_scale $original")
            } finally {
                try {
                    shell("wm size ${originalSize ?: "reset"}")
                } finally {
                    try {
                        shell("wm density ${originalDensity ?: "reset"}")
                    } finally {
                        localeManager.applicationLocales = originalLocales
                    }
                }
            }
            assertEquals(originalLocales, localeManager.applicationLocales)
            assertEquals(original, shell("settings get system font_scale").trim())
            assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exercise(language: String, scale: Float) {
        val review = ExternalAfirmaFetchPrompt(
            UUID.randomUUID(), SERVER, DESTINATION, AfirmaServletOperation.SIGN,
        )
        val state = mutableStateOf(review)
        var confirms = 0
        var dismisses = 0
        lateinit var localized: android.content.Context
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(language, activity.resources.configuration.locales[0].language)
                localized = activity
                activity.setContent {
                    check(LocalDensity.current.fontScale == scale)
                    MaterialTheme {
                        ExternalAfirmaFetchDialog(state.value, { confirms++ }, { dismisses++ })
                    }
                }
            }
            fun label(id: Int) = localized.getString(id)
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNodeWithTag(DIALOG).assertIsDisplayed()
            assertFullText(label(R.string.wave13_afirma_download_question))
            val confirm = assertAction(CONFIRM, label(R.string.external_afirma_fetch_confirm))
            val cancel = assertAction(DISMISS, label(R.string.cancel))
            assertEquals(confirm.left, cancel.left, 1f)
            assertEquals(confirm.right, cancel.right, 1f)
            assertTrue("Review actions overlap", confirm.bottom <= cancel.top + 1f)
            rule.onNodeWithText(DESTINATION, substring = true).performScrollTo().assertIsDisplayed()
            rule.runOnIdle { assertEquals(0, confirms); assertEquals(0, dismisses) }
            deliverTwice(CONFIRM)
            rule.onNodeWithTag(CONFIRM).assertIsNotEnabled()
            rule.onNodeWithTag(DISMISS).assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(1, confirms)
                assertEquals(0, dismisses)
                state.value = review.copy(loading = true)
            }

            assertFullText(label(R.string.wave13_afirma_loading))
            rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
            rule.onNodeWithTag("afirma-retrieval-progress").performScrollTo().assertIsDisplayed()
            exerciseDetails(localized)
            assertAction(DISMISS, label(R.string.cancel))
            deliverTwice(DISMISS)
            rule.runOnIdle {
                assertEquals(1, confirms)
                assertEquals(1, dismisses)
                state.value = review.copy(problem = AfirmaRetrievalProblem.CANCELLED)
            }

            assertFullText(label(R.string.wave13_afirma_stopped))
            rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
            exerciseDetails(localized)
            assertAction(DISMISS, label(R.string.native_afirma_close))
            deliverTwice(DISMISS)
            rule.runOnIdle {
                assertEquals(1, confirms)
                assertEquals(2, dismisses)
                state.value = review.copy(token = UUID.randomUUID())
            }
            assertFullText(label(R.string.wave13_afirma_download_question))
            assertAction(DISMISS, label(R.string.cancel))
            rule.onNodeWithTag(DISMISS).performTouchInput { click() }
            rule.onNodeWithTag(DISMISS).assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(1, confirms)
                assertEquals(3, dismisses)
            }
        }
    }

    private fun exerciseDetails(context: android.content.Context) {
        rule.onNodeWithText(DESTINATION, substring = true).assertDoesNotExist()
        val toggle = rule.onNodeWithTag("afirma-retrieval-details-toggle")
        toggle.performScrollTo().assertIsDisplayed()
        assertFullText(context.getString(R.string.wave20_retrieval_show_details))
        toggle.performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        rule.onNodeWithText(DESTINATION, substring = true).performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().assertIsDisplayed()
        assertFullText(context.getString(R.string.wave20_retrieval_hide_details))
        // Leave the review scrolled with expanded details; the next state must reset it.
        rule.onNodeWithText(DESTINATION, substring = true).performScrollTo().assertIsDisplayed()
    }

    private fun deliverTwice(tag: String) {
        rule.onNodeWithTag(tag).assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick) { action ->
                action()
                action() // A stale or re-entrant delivery must not call user code twice.
            }
    }

    private fun assertAction(tag: String, label: String): Rect {
        val node = rule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
        val bounds = fullBounds(node)
        assertTrue("Touch target too short: $tag", bounds.height >= 47f)
        assertTrue("Action not full width: $tag", bounds.width >= 160f)
        val text = assertFullText(label)
        assertTrue(text.left >= bounds.left - 1f && text.right <= bounds.right + 1f)
        assertTrue(text.top >= bounds.top - 1f && text.bottom <= bounds.bottom + 1f)
        return bounds
    }

    private fun assertFullText(label: String): Rect {
        val node = rule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        assertEquals(1, results.size)
        val layout = results.single()
        assertTrue("Missing lines: $label", layout.lineCount > 0)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $label", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $label", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $label", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $label", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $label", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        val bounds = fullBounds(node)
        assertEquals(layout.size.width.toFloat(), bounds.width, 2f)
        assertEquals(layout.size.height.toFloat(), bounds.height, 2f)
        return bounds
    }

    private fun fullBounds(node: SemanticsNodeInteraction): Rect {
        val semantics = node.fetchSemanticsNode()
        val bounds = semantics.boundsInRoot
        assertEquals(semantics.size.width.toFloat(), bounds.width, 2f)
        assertEquals(semantics.size.height.toFloat(), bounds.height, 2f)
        return bounds
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private companion object {
        const val TIMEOUT = 25_000L
        const val DIALOG = "external-afirma-fetch"
        const val CONFIRM = "external-afirma-fetch-confirm"
        const val DISMISS = "external-afirma-fetch-dismiss"
        val SERVER = "https://retrieve.example/" + "request-path/".repeat(8)
        val DESTINATION = "https://recipient.example/" + "response-path/".repeat(8)
    }
}
