package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.ClipboardManager
import android.content.res.Configuration
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.BROWSER_PROFILE_STATUS_TAG
import dev.junta.firmamobile.ui.BROWSER_PROFILE_TITLE_TAG
import dev.junta.firmamobile.ui.BrowserSiteInformationDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real API 36 dialog, physical 320dp viewport and native nonlinear system font scaling. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave31SiteIdentityReadableInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun fullIdentityAndActionsAt320DpInEveryLocale() {
        val context = instrumentation.targetContext
        val localeManager = checkNotNull(context.getSystemService(LocaleManager::class.java))
        val originalLocales = localeManager.applicationLocales
        val originalEffectiveLocales = context.resources.configuration.locales
        val originalScale = shell("settings get system font_scale").trim()
        val originalConfigurationScale = originalScale.toFloatOrNull() ?: 1f
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        // Preserve the test failure; every independent cleanup failure is retained as suppressed.
        var failure: Throwable? = null
        fun restore(action: () -> Unit) {
            try {
                action()
            } catch (problem: Throwable) {
                val primary = failure
                if (primary == null) failure = problem else primary.addSuppressed(problem)
            }
        }
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                for (language in listOf("es", "en", "ca", "eu", "gl")) {
                    val requested = LocaleList.forLanguageTags(language)
                    localeManager.applicationLocales = requested
                    assertEquals(requested, localeManager.applicationLocales)
                    exercise(scale, language)
                }
            }
        } catch (problem: Throwable) {
            failure = problem
        } finally {
            try {
                restore {
                    localeManager.applicationLocales = originalLocales
                    assertEquals(originalLocales, localeManager.applicationLocales)
                }
            } finally {
                try {
                    restore {
                        shell(if (originalScale == "null") "settings delete system font_scale"
                            else "settings put system font_scale $originalScale")
                        assertEquals(originalScale, shell("settings get system font_scale").trim())
                    }
                } finally {
                    try {
                        restore {
                            shell("wm size ${originalSize ?: "reset"}")
                            assertEquals(
                                originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")),
                            )
                        }
                    } finally {
                        restore {
                            shell("wm density ${originalDensity ?: "reset"}")
                            assertEquals(
                                originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")),
                            )
                        }
                    }
                }
            }
            restore {
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        var restored = false
                        scenario.onActivity { activity ->
                            val config = activity.resources.configuration
                            restored = abs(config.fontScale - originalConfigurationScale) < FONT_SCALE_EPSILON &&
                                config.locales == originalEffectiveLocales
                        }
                        restored
                    }
                }
            }
        }
        failure?.let { throw it }
    }

    private fun matchesConfiguration(config: Configuration, language: String, scale: Float): Boolean =
        config.locales[0].language == language && abs(config.fontScale - scale) < FONT_SCALE_EPSILON &&
            config.screenWidthDp == 320 && config.densityDpi == 160

    private fun exercise(scale: Float, language: String) {
        val open = mutableStateOf(true)
        val invalid = mutableStateOf(false)
        var dismissals = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var dialogTitle: String
            lateinit var trust: String
            lateinit var expectedStatus: String
            lateinit var fallback: String
            lateinit var fallbackStatus: String
            lateinit var copyLabel: String
            lateinit var copied: String
            lateinit var closeLabel: String
            lateinit var signIn: String
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var ready = false
                scenario.onActivity { activity ->
                    ready = matchesConfiguration(activity.resources.configuration, language, scale)
                }
                ready
            }
            scenario.onActivity { activity ->
                assertEquals(language, activity.resources.configuration.locales[0].language)
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                dialogTitle = activity.getString(R.string.browser_site_information)
                trust = activity.getString(R.string.browser_site_status)
                expectedStatus = activity.getString(R.string.browser_host_and_trust, HOST, trust)
                fallback = activity.getString(R.string.browser_address_unavailable)
                fallbackStatus = activity.getString(R.string.browser_host_and_trust, fallback, trust)
                copyLabel = activity.getString(R.string.wave12_portal_info_copy)
                copied = activity.getString(R.string.wave21_site_info_copied)
                closeLabel = activity.getString(R.string.close)
                signIn = activity.getString(R.string.wave12_portal_info_sign_in)
                activity.setContent {
                    assertEquals(scale, LocalDensity.current.fontScale, 0f)
                    JuntaFirmaTheme {
                        if (open.value) {
                            BrowserSiteInformationDialog(
                                profileName = if (invalid.value) null else NAME,
                                host = if (invalid.value) INVALID_HOST else HOST,
                                trustLabel = trust,
                                onDismiss = {
                                    dismissals++
                                    open.value = false
                                },
                            )
                        }
                    }
                }
            }
            // AlertDialog owns a separate window; wait for its native resource configuration too.
            rule.waitUntil(timeoutMillis = TIMEOUT) { dialogConfigurationMatches(language, scale) }
            rule.onNodeWithTag(DIALOG).assertIsDisplayed()
            assertFullText(rule.onNodeWithText(dialogTitle, useUnmergedTree = true), dialogTitle, mustWrap = false)

            val title = rule.onNodeWithTag(BROWSER_PROFILE_TITLE_TAG, useUnmergedTree = true)
            val status = rule.onNodeWithTag(BROWSER_PROFILE_STATUS_TAG, useUnmergedTree = true)
            val copy = rule.onNodeWithTag(COPY)
            val close = rule.onNodeWithTag(CLOSE)
            val scroll = rule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                    hasAnyDescendant(hasTestTag(BROWSER_PROFILE_TITLE_TAG)),
                useUnmergedTree = true,
            )
            assertFullText(title, NAME, mustWrap = true)
            assertFullText(status, expectedStatus, mustWrap = true)
            assertReachable(scroll, listOf(title, status), scale)
            val signInText = rule.onNodeWithText(signIn, useUnmergedTree = true)
            assertFullText(signInText, signIn, mustWrap = false)
            signInText.performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed().assertHasClickAction().assertTextEquals(closeLabel)
            copy.performScrollTo().assertIsDisplayed().assertHasClickAction().assertTextEquals(copyLabel)
            assertTouchTarget(copy, copyLabel)
            assertTouchTarget(close, closeLabel)
            assertFullText(rule.onNodeWithText(copyLabel, useUnmergedTree = true), copyLabel, mustWrap = false)
            assertFullText(rule.onNodeWithText(closeLabel, useUnmergedTree = true), closeLabel, mustWrap = false)
            copy.performClick()
            val feedback = rule.onNodeWithTag(FEEDBACK, useUnmergedTree = true)
            assertFullText(feedback, copied, mustWrap = false)
            feedback.performScrollTo().assertIsDisplayed()
            scenario.onActivity { activity ->
                val clipboard = activity.getSystemService(ClipboardManager::class.java)
                assertEquals(HOST, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
            }
            close.assertIsDisplayed()
            rule.runOnIdle { invalid.value = true }
            copy.assertDoesNotExist()
            rule.onNodeWithTag(FEEDBACK).assertDoesNotExist()
            assertFullText(title, fallback, mustWrap = false)
            assertFullText(status, fallbackStatus, mustWrap = false)
            assertReachable(scroll, listOf(title, status), scale, requireOverflow = false)
            assertTouchTarget(close, closeLabel)
            close.assertIsDisplayed().performClick()
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle { assertEquals(1, dismissals) }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun dialogConfigurationMatches(language: String, scale: Float): Boolean {
        var ready = false
        instrumentation.runOnMainSync {
            val roots = WindowInspector.getGlobalWindowViews()
                .filter { it.isAttachedToWindow && it.isShown }
                .flatMap(::nativeRoots)
                .filter { containsDialog(it.semanticsOwner.unmergedRootSemanticsNode) }
            ready = roots.singleOrNull()?.view?.resources?.configuration?.let {
                matchesConfiguration(it, language, scale)
            } == true
        }
        return ready
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun nativeRoots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { nativeRoots(view.getChildAt(it)) }
        else -> emptyList()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun containsDialog(node: SemanticsNode): Boolean =
        node.config.getOrNull(SemanticsProperties.TestTag) == DIALOG || node.children.any(::containsDialog)

    private fun assertTouchTarget(node: SemanticsNodeInteraction, label: String) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("Touch target below 48dp: $label", bounds.width >= 48.dp && bounds.height >= 48.dp)
    }

    private fun assertFullText(node: SemanticsNodeInteraction, expected: String, mustWrap: Boolean) {
        node.assertTextEquals(expected)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        val layout = layouts.single()
        assertEquals(expected, layout.layoutInput.text.text)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        // Assert actual coverage and bounds, including ellipsis and vertical clipping.
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $expected", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $expected", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $expected", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $expected", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $expected", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        assertEquals(expected.length, layout.getLineEnd(layout.lineCount - 1))
        if (mustWrap) assertTrue("Expected more than two lines: $expected", layout.lineCount > 2)
    }

    // A text node may be taller than the viewport. Verify both ends of its unclipped
    // bounds are within the continuous scrollable interval, not just a visible fragment.
    private fun assertReachable(
        scroll: SemanticsNodeInteraction,
        nodes: List<SemanticsNodeInteraction>,
        scale: Float,
        requireOverflow: Boolean = true,
    ) {
        rule.waitForIdle()
        fun scrollRange() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val initialMax = scrollRange().maxValue()
        if (scale == 2f && requireOverflow) assertTrue("Expected scrollable content at 200%", initialMax > 0f)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -initialMax) }
        rule.waitUntil(timeoutMillis = TIMEOUT) { scrollRange().value() <= 1f }
        val viewport = scroll.getUnclippedBoundsInRoot()
        assertTrue(viewport.width > 0.dp && viewport.height > 0.dp)
        for (node in nodes) {
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(bounds.top >= viewport.top - 1.dp)
            assertTrue(bounds.left >= viewport.left - 1.dp && bounds.right <= viewport.right + 1.dp)
        }
        rule.waitForIdle()
        scrollToBottom(scroll)
        for (node in nodes) {
            assertTrue(node.getUnclippedBoundsInRoot().bottom <= viewport.bottom + 1.dp)
            node.performScrollTo().assertIsDisplayed()
            rule.waitForIdle()
            // Return to the end before checking the next node.
            scrollToBottom(scroll)
        }
    }

    private fun scrollToBottom(scroll: SemanticsNodeInteraction) {
        fun scrollRange() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        repeat(MAX_SCROLL_ATTEMPTS) {
            rule.waitForIdle()
            val current = scrollRange()
            val remaining = current.maxValue() - current.value()
            if (remaining <= 1f) return
            val target = current.value() + remaining
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, remaining)) }
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                val latest = scrollRange()
                latest.value() >= target - 1f || latest.value() >= latest.maxValue() - 1f
            }
        }
        val finalRange = scrollRange()
        assertTrue(
            "Failed to reach scroll bottom: ${finalRange.value()} / ${finalRange.maxValue()}",
            finalRange.value() >= finalRange.maxValue() - 1f,
        )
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
        const val FONT_SCALE_EPSILON = 0.01f
        const val MAX_SCROLL_ATTEMPTS = 8
        const val NAME = "Sede electrónica de la Consejería de Presidencia, Administración Pública, " +
            "Interior y Diálogo Social de la Junta de Andalucía"
        val HOST = "a".repeat(63) + "." + "b".repeat(63) + ".sede.administracion.example.es"
        const val INVALID_HOST = "https://sede.example.es/private?token=hidden"
        const val DIALOG = "browser-site-information"
        const val COPY = "browser-site-information-copy"
        const val CLOSE = "browser-site-information-close"
        const val FEEDBACK = "browser-site-information-copy-feedback"
    }
}
