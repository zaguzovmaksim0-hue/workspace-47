package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.ExternalAppConsentDetails
import dev.junta.firmamobile.ui.ExternalAppConsentDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real dialog windows, native locale and font scaling, no external launches or network. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave34ExternalHandoffShortViewportInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val locales = context.getSystemService(LocaleManager::class.java)!!

    @Test fun shortLandscapeAt200Percent() = exerciseMatrix("720x320", Configuration.ORIENTATION_LANDSCAPE)

    @Test fun narrowPortraitAt200Percent() = exerciseMatrix("320x720", Configuration.ORIENTATION_PORTRAIT)

    private fun exerciseMatrix(size: String, orientation: Int) {
        val originalLocales = locales.applicationLocales
        val originalScale = shell("settings get system font_scale").trim()
        val originalConfigurationScale = context.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size $size")
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0f)
            for (language in listOf("es", "en", "ca", "gl", "eu")) {
                val requested = LocaleList.forLanguageTags(language)
                locales.applicationLocales = requested
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    locales.applicationLocales == requested && matchesViewport(
                        context.resources.configuration, language, orientation,
                    )
                }
                for (state in HandoffState.entries) {
                    exercise(state, language, orientation)
                }
            }
        } finally {
            try {
                locales.applicationLocales = originalLocales
                rule.waitUntil(timeoutMillis = TIMEOUT) { locales.applicationLocales == originalLocales }
                assertEquals(originalLocales, locales.applicationLocales)
            } finally {
                try {
                    shell(if (originalScale == "null") "settings delete system font_scale"
                        else "settings put system font_scale $originalScale")
                    assertEquals(originalScale, shell("settings get system font_scale").trim())
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        context.resources.configuration.fontScale == originalConfigurationScale
                    }
                } finally {
                    try {
                        shell("wm size ${originalSize ?: "reset"}")
                        assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
                    } finally {
                        shell("wm density ${originalDensity ?: "reset"}")
                        assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
                    }
                }
            }
        }
    }

    private fun matchesViewport(config: Configuration, language: String, orientation: Int): Boolean =
        config.locales[0].language == language && config.fontScale == 2f &&
            config.orientation == orientation &&
            if (orientation == Configuration.ORIENTATION_PORTRAIT) config.screenWidthDp == 320
            else config.screenHeightDp in 1..320

    private fun exercise(state: HandoffState, language: String, orientation: Int) {
        // canOpenApp is the existing presentation contract, not a PackageManager availability query.
        val packageName = if (state.canOpen) context.packageName else "invalid\npackage"
        val details = ExternalAppConsentDetails(SOURCE, SCHEME, packageName, if (state.hasWeb) HOST else null)
        assertEquals(state.canOpen, details.canOpenApp)
        assertEquals(state.hasWeb, details.fallbackHost != null)
        val calls = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var expanded: String
            lateinit var collapsed: String
            lateinit var guidance: String
            lateinit var webLabel: String
            scenario.onActivity { activity ->
                assertTrue(matchesViewport(activity.resources.configuration, language, orientation))
                expanded = activity.getString(R.string.native_consent_expanded)
                collapsed = activity.getString(R.string.native_consent_collapsed)
                guidance = activity.getString(when (state) {
                    HandoffState.INSTALLED_WEB -> R.string.wave18_handoff_return
                    HandoffState.MISSING_WEB -> R.string.wave18_handoff_unavailable_web
                    HandoffState.MISSING_NO_WEB -> R.string.wave25_handoff_no_alternative
                })
                webLabel = activity.getString(
                    if (state.canOpen) R.string.wave12_handoff_web_alternative else R.string.wave25_handoff_open_web,
                    HOST,
                )
                activity.setContent {
                    MaterialTheme {
                        ExternalAppConsentDialog(details, { calls += OPEN }, { calls += WEB }, { calls += CANCEL })
                    }
                }
            }
            rule.onNodeWithTag(DIALOG).assertIsDisplayed()
            rule.onAllNodes(
                hasAnyAncestor(hasTestTag(DIALOG)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true,
            ).assertCountEquals(1)
            rule.onNodeWithTag("external-app-source").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(SOURCE, substring = true).assertExists()
            rule.onNodeWithText(guidance).performScrollTo().assertIsDisplayed()
            verifyDisclosure(expanded, collapsed, details.requestedPackage)
            rule.runOnIdle { assertTrue(calls.isEmpty()) }
            if (state.hasWeb) {
                rule.onNodeWithText(webLabel, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            } else {
                rule.onNodeWithTag(WEB).assertDoesNotExist()
            }
            verifyActions(state, calls)
        }
    }

    private fun verifyDisclosure(expanded: String, collapsed: String, packageName: String?) {
        val toggle = rule.onNodeWithTag(TOGGLE)
        assertCollapsed(collapsed, packageName)
        assertReachable(toggle)
        toggle.performTouchInput { click() }
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expanded))
        rule.onNodeWithTag(BODY, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(SCHEME, substring = true, useUnmergedTree = true).assertExists()
        packageName?.let {
            rule.onNodeWithText(it, substring = true, useUnmergedTree = true).assertExists()
        }
        assertReachable(toggle)
        toggle.performTouchInput { click() }
        assertCollapsed(collapsed, packageName)
    }

    private fun assertCollapsed(collapsed: String, packageName: String?) {
        rule.onNodeWithTag(TOGGLE).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsed),
        )
        rule.onNodeWithTag(BODY, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(SCHEME, substring = true, useUnmergedTree = true).assertDoesNotExist()
        packageName?.let {
            rule.onNodeWithText(it, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun verifyActions(state: HandoffState, calls: List<String>) {
        val tags = when (state) {
            HandoffState.INSTALLED_WEB -> listOf(OPEN, WEB, CANCEL)
            HandoffState.MISSING_WEB -> listOf(WEB, OPEN, CANCEL)
            HandoffState.MISSING_NO_WEB -> listOf(CANCEL)
        }
        for (tag in listOf(OPEN, WEB, CANCEL)) {
            rule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(if (tag in tags) 1 else 0)
        }
        val expected = mutableListOf<String>()
        for (tag in tags) {
            val node = rule.onNodeWithTag(tag)
            assertReachable(node)
            if (tag == OPEN && !state.canOpen) {
                node.assertIsNotEnabled()
                node.performTouchInput { click() }
            } else {
                node.assertIsEnabled()
                node.performTouchInput { click() }
                expected += tag
            }
            rule.runOnIdle { assertEquals(expected, calls) }
        }
    }

    private fun assertReachable(node: SemanticsNodeInteraction) {
        node.performScrollTo().assertIsDisplayed()
        val full = node.getUnclippedBoundsInRoot()
        val visible = node.fetchSemanticsNode().boundsInRoot
        assertTrue(full.width >= 48.dp && full.height >= 48.dp)
        val density = rule.density
        assertEquals(density.run { full.width.toPx() }, visible.width, 1f)
        assertEquals(density.run { full.height.toPx() }, visible.height, 1f)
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

    private enum class HandoffState(val canOpen: Boolean, val hasWeb: Boolean) {
        INSTALLED_WEB(true, true),
        MISSING_WEB(false, true),
        MISSING_NO_WEB(false, false),
    }

    private companion object {
        const val TIMEOUT = 25_000L
        const val SOURCE = "sede.example.es"
        const val SCHEME = "syntheticauth"
        const val HOST = "web.example.es"
        const val DIALOG = "external-app-dialog"
        const val OPEN = "external-app-open"
        const val WEB = "external-app-web"
        const val CANCEL = "external-app-cancel"
        const val TOGGLE = "handoff-details-toggle"
        const val BODY = "handoff-details-body"
    }
}
