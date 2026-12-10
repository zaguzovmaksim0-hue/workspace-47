package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.BrowserSiteInformationDialog
import dev.junta.firmamobile.ui.copyPortalHost
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave21SiteInfoCopyInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun narrowDoubleFontDialogAllowsRepeatedCopyAndDismiss() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val localeManager = context.getSystemService(LocaleManager::class.java)
        val originalLocales = localeManager.applicationLocales
        val originalScale = shell("settings get system font_scale")
        val originalEffectiveScale = context.resources.configuration.fontScale
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").toFloat(), 0f)
            rule.waitUntil(timeoutMillis = 10_000) { context.resources.configuration.fontScale == 2f }
            for (language in listOf("es", "en", "ca", "eu", "gl")) {
                localeManager.applicationLocales = LocaleList.forLanguageTags(language)
                assertEquals(language, localeManager.applicationLocales[0].language)
                rule.waitUntil(timeoutMillis = 10_000) {
                    context.resources.configuration.locales[0].language == language
                }
                exerciseLocale(language)
            }
        } finally {
            try {
                localeManager.applicationLocales = originalLocales
                assertEquals(originalLocales, localeManager.applicationLocales)
            } finally {
                shell(
                    if (originalScale == "null") "settings delete system font_scale"
                    else "settings put system font_scale $originalScale",
                )
                assertEquals(originalScale, shell("settings get system font_scale"))
                rule.waitUntil(timeoutMillis = 10_000) {
                    context.resources.configuration.fontScale == originalEffectiveScale
                }
            }
        }
    }

    private fun exerciseLocale(language: String) {
        val host = mutableStateOf("a".repeat(63) + "." + "b".repeat(63) + ".example.es")
        val open = mutableStateOf(true)
        val allowCopy = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var label: String
            lateinit var copied: String
            lateinit var failed: String
            scenario.onActivity { activity ->
                assertEquals(language, activity.resources.configuration.locales[0].language)
                assertEquals(2f, activity.resources.configuration.fontScale, 0f)
                label = activity.getString(R.string.wave12_portal_info_copy)
                copied = activity.getString(R.string.wave21_site_info_copied)
                failed = activity.getString(R.string.wave21_site_info_copy_failed)
                activity.setContent {
                    val configuration = Configuration(LocalConfiguration.current)
                    val narrowDensity = LocalDensity.current.density * configuration.screenWidthDp / 320f
                    configuration.screenWidthDp = 320
                    configuration.fontScale = 2f
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(narrowDensity, 2f),
                    ) {
                        JuntaFirmaTheme {
                            if (open.value) {
                                BrowserSiteInformationDialog(
                                    null, host.value, "Current site",
                                    copyHost = { ctx, address, title ->
                                        allowCopy.value && copyPortalHost(ctx, address, title)
                                    },
                                ) { open.value = false }
                            }
                        }
                    }
                }
            }
            val copy = rule.onNodeWithTag(COPY)
            val close = rule.onNodeWithTag(CLOSE)
            val feedback = rule.onNodeWithTag(FEEDBACK)
            close.assertIsDisplayed().assertHasClickAction()
            val closeBounds = close.getUnclippedBoundsInRoot()
            copy.performScrollTo().assertIsDisplayed().assertTextEquals(label)
            val bounds = copy.getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
            assertFeedback(feedback, "")
            copy.performClick()
            assertRetained(feedback, copied)
            copy.performScrollTo().performClick()
            assertFeedback(feedback, "$copied (2)")
            rule.runOnIdle { allowCopy.value = false }
            copy.performScrollTo().performClick()
            assertRetained(feedback, "$failed (3)")
            copy.performScrollTo().performClick()
            assertFeedback(feedback, "$failed (4)")
            rule.runOnIdle { allowCopy.value = true }
            copy.performScrollTo().performClick()
            assertFeedback(feedback, "$copied (5)")
            copy.assertTextEquals(label)
            close.assertIsDisplayed()
            assertEquals(closeBounds, close.getUnclippedBoundsInRoot())

            rule.runOnIdle { host.value = "other.example.es" }
            assertFeedback(feedback, "")
            copy.performScrollTo().performClick()
            assertFeedback(feedback, copied)
            close.performClick()
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle { open.value = true }
            assertFeedback(feedback, "")
            copy.performScrollTo().performClick()
            assertFeedback(feedback, copied)
            rule.runOnIdle { host.value = "" }
            copy.assertDoesNotExist()
            feedback.assertDoesNotExist()
            close.assertIsDisplayed().performClick()
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
        }
    }

    private fun assertRetained(feedback: SemanticsNodeInteraction, expected: String) {
        assertFeedback(feedback, expected)
        rule.mainClock.advanceTimeBy(3_100)
        SystemClock.sleep(2_700)
        assertFeedback(feedback, expected)
    }

    private fun assertFeedback(feedback: SemanticsNodeInteraction, expected: String) {
        feedback.assertTextEquals(expected)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        if (expected.isNotEmpty()) {
            feedback.performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            feedback.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            assertEquals(1, layouts.size)
            val layout = layouts.single()
            assertTrue("Missing lines: $expected", layout.lineCount > 0)
            // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
            assertEquals(expected.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertFalse("Ellipsized feedback: $expected", layout.isLineEllipsized(line))
                assertTrue("Clipped left: $expected", layout.getLineLeft(line) >= -1f)
                assertTrue("Clipped right: $expected", layout.getLineRight(line) <= layout.size.width + 1f)
                assertTrue("Clipped top: $expected", layout.getLineTop(line) >= -1f)
                assertTrue("Clipped bottom: $expected", layout.getLineBottom(line) <= layout.size.height + 1f)
            }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }

    private companion object {
        const val COPY = "browser-site-information-copy"
        const val CLOSE = "browser-site-information-close"
        const val FEEDBACK = "browser-site-information-copy-feedback"
        const val DIALOG = "browser-site-information"
    }
}
