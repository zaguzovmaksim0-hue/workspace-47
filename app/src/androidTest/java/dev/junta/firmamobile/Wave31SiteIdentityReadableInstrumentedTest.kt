package dev.junta.firmamobile

import android.content.ClipboardManager
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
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
import java.util.Locale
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
        val originalScale = shell("settings get system font_scale").trim()
        val originalConfigurationScale = instrumentation.targetContext.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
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
                    exercise(scale, language)
                }
            }
        } finally {
            try {
                shell(if (originalScale == "null") "settings delete system font_scale"
                    else "settings put system font_scale $originalScale")
            } finally {
                try {
                    shell("wm size ${originalSize ?: "reset"}")
                } finally {
                    shell("wm density ${originalDensity ?: "reset"}")
                }
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalConfigurationScale
            }
            assertEquals(originalScale, shell("settings get system font_scale").trim())
            assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
        }
    }

    private fun exercise(scale: Float, language: String) {
        val open = mutableStateOf(true)
        val invalid = mutableStateOf(false)
        var dismissals = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var trust: String
            lateinit var expectedStatus: String
            lateinit var fallback: String
            lateinit var fallbackStatus: String
            lateinit var copyLabel: String
            lateinit var copied: String
            lateinit var closeLabel: String
            lateinit var signIn: String
            scenario.onActivity { activity ->
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                val config = Configuration(activity.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(language))
                }
                val localized = activity.createConfigurationContext(config)
                trust = localized.getString(R.string.browser_site_status)
                expectedStatus = localized.getString(R.string.browser_host_and_trust, HOST, trust)
                fallback = localized.getString(R.string.browser_address_unavailable)
                fallbackStatus = localized.getString(R.string.browser_host_and_trust, fallback, trust)
                copyLabel = localized.getString(R.string.wave12_portal_info_copy)
                copied = localized.getString(R.string.wave21_site_info_copied)
                closeLabel = localized.getString(R.string.close)
                signIn = localized.getString(R.string.wave12_portal_info_sign_in)
                activity.setContent {
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalContext provides localized,
                        LocalResources provides localized.resources,
                    ) {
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
            }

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
            rule.onNodeWithText(signIn, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed().assertHasClickAction().assertTextEquals(closeLabel)
            copy.performScrollTo().assertIsDisplayed().assertHasClickAction().assertTextEquals(copyLabel)
            val copyBounds = copy.getUnclippedBoundsInRoot()
            assertTrue(copyBounds.width >= 48.dp && copyBounds.height >= 48.dp)
            copy.performClick()
            rule.onNodeWithTag(FEEDBACK).assertTextEquals(copied)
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
            title.performScrollTo().assertIsDisplayed()
            status.performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed().performClick()
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle { assertEquals(1, dismissals) }
        }
    }

    private fun assertFullText(node: SemanticsNodeInteraction, expected: String, mustWrap: Boolean) {
        node.assertTextEquals(expected)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        val layout = layouts.single()
        assertEquals(expected, layout.layoutInput.text.text)
        assertFalse("Clipped text: $expected", layout.hasVisualOverflow)
        assertEquals(expected.length, layout.getLineEnd(layout.lineCount - 1))
        if (mustWrap) assertTrue("Expected more than two lines: $expected", layout.lineCount > 2)
    }

    // A text node may be taller than the viewport. Verify both ends of its unclipped
    // bounds are within the continuous scrollable interval, not just a visible fragment.
    private fun assertReachable(
        scroll: SemanticsNodeInteraction,
        nodes: List<SemanticsNodeInteraction>,
        scale: Float,
    ) {
        val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val maximum = range.maxValue()
        if (scale == 2f) assertTrue("Expected scrollable content at 200%", maximum > 0f)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -maximum) }
        rule.waitUntil(timeoutMillis = TIMEOUT) { range.value() <= 1f }
        val viewport = scroll.getUnclippedBoundsInRoot()
        assertTrue(viewport.width > 0.dp && viewport.height > 0.dp)
        for (node in nodes) {
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(bounds.top >= viewport.top - 1.dp)
            assertTrue(bounds.left >= viewport.left - 1.dp && bounds.right <= viewport.right + 1.dp)
        }
        if (maximum > 0f) {
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, maximum)) }
        }
        rule.waitUntil(timeoutMillis = TIMEOUT) { range.value() >= maximum - 1f }
        for (node in nodes) {
            assertTrue(node.getUnclippedBoundsInRoot().bottom <= viewport.bottom + 1.dp)
            node.performScrollTo().assertIsDisplayed()
            // Return to the end before checking the next node.
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, maximum) }
            rule.waitUntil(timeoutMillis = TIMEOUT) { range.value() >= maximum - 1f }
        }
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
