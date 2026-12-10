package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.ExternalAppConsentDetails
import dev.junta.firmamobile.ui.ExternalAppConsentDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real dialog window, real system font scaling, synthetic local callbacks only. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave25ExternalAppRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun recoveryMatrixAt320DpAndBothFontScales() {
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
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    val config = instrumentation.targetContext.resources.configuration
                    config.fontScale == scale && config.screenWidthDp == 320
                }
                for (canOpen in listOf(true, false)) {
                    for (hasWeb in listOf(true, false)) {
                        exercise(canOpen, hasWeb, scale)
                    }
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

    private fun exercise(canOpen: Boolean, hasWeb: Boolean, scale: Float) {
        val details = ExternalAppConsentDetails(
            "sede.example.es", "clave", if (canOpen) null else "invalid\npackage",
            if (hasWeb) HOST else null,
        )
        assertEquals(canOpen, details.canOpenApp)
        assertEquals(hasWeb, details.fallbackHost != null)
        val calls = mutableListOf<String>()
        val tags = actionTags(canOpen, hasWeb)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var title: String
            lateinit var guidance: String
            lateinit var labels: Map<String, String>
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                title = activity.getString(R.string.external_app_title)
                guidance = activity.getString(when {
                    canOpen -> R.string.wave18_handoff_return
                    hasWeb -> R.string.wave18_handoff_unavailable_web
                    else -> R.string.wave25_handoff_no_alternative
                })
                labels = mapOf(
                    OPEN to activity.getString(R.string.external_app_open),
                    WEB to activity.getString(
                        if (canOpen) R.string.wave12_handoff_web_alternative else R.string.wave25_handoff_open_web,
                        HOST,
                    ),
                    CANCEL to activity.getString(if (!canOpen && !hasWeb) R.string.close else R.string.cancel),
                )
                activity.setContent {
                    MaterialTheme {
                        ExternalAppConsentDialog(details, { calls += OPEN }, { calls += WEB }, { calls += CANCEL })
                    }
                }
            }
            rule.onAllNodesWithTag("external-app-dialog").assertCountEquals(1)
            assertFullText(title)
            rule.onNodeWithTag("external-app-source").performScrollTo().assertIsDisplayed()
            assertFullText(guidance)
            assertActions(tags, labels, canOpen)
            rule.runOnIdle { assertEquals(emptyList<String>(), calls) }
            val expected = mutableListOf<String>()
            for (tag in tags.filter { it != OPEN || canOpen }) {
                rule.onNodeWithTag(tag).performScrollTo().assertIsEnabled().performClick()
                expected += tag
                rule.runOnIdle { assertEquals(expected, calls) }
            }
        }
    }

    private fun actionTags(canOpen: Boolean, hasWeb: Boolean): List<String> = when {
        canOpen && hasWeb -> listOf(OPEN, WEB, CANCEL)
        canOpen -> listOf(OPEN, CANCEL)
        hasWeb -> listOf(WEB, OPEN, CANCEL)
        else -> listOf(CANCEL)
    }

    private fun assertActions(tags: List<String>, labels: Map<String, String>, canOpen: Boolean) {
        for (tag in listOf(OPEN, WEB, CANCEL)) {
            rule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(if (tag in tags) 1 else 0)
        }
        val scrollMatcher = hasAnyAncestor(hasTestTag("external-app-dialog")) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        rule.onAllNodes(scrollMatcher, useUnmergedTree = true).assertCountEquals(1)
        val scroll = rule.onNode(scrollMatcher, useUnmergedTree = true)
        // Compare content coordinates rather than requiring every action to fit in the viewport at once.
        val bounds = tags.map { tag ->
            val node = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            if (tag == OPEN && !canOpen) node.assertIsNotEnabled() else node.assertIsEnabled()
            assertFullText(checkNotNull(labels[tag]))
            node.performScrollTo().assertIsDisplayed()
            assertFullBounds(node)
            val rect = node.getUnclippedBoundsInRoot()
            assertTrue("Action width: $tag", rect.right - rect.left >= 48.dp)
            assertTrue("Action height: $tag", rect.bottom - rect.top >= 48.dp)
            val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val offset = rule.density.run { range.value().toDp() }
            DpRect(rect.left, rect.top + offset, rect.right, rect.bottom + offset)
        }
        bounds.zipWithNext().forEach { (upper, lower) ->
            assertTrue(upper.bottom <= lower.top)
            assertEquals(upper.left, lower.left)
            assertEquals(upper.right, lower.right)
        }
    }

    private fun assertFullText(text: String) {
        val node = rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertFullBounds(node)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Missing text layout: $text", layouts.isNotEmpty())
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        for (layout in layouts) {
            assertTrue("Missing lines: $text", layout.lineCount > 0)
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
                assertTrue("Clipped left: $text", layout.getLineLeft(line) >= -1f)
                assertTrue("Clipped right: $text", layout.getLineRight(line) <= layout.size.width + 1f)
                assertTrue("Clipped top: $text", layout.getLineTop(line) >= -1f)
                assertTrue("Clipped bottom: $text", layout.getLineBottom(line) <= layout.size.height + 1f)
            }
        }
    }

    private fun assertFullBounds(node: SemanticsNodeInteraction) {
        val unclipped = node.getUnclippedBoundsInRoot()
        val clipped = node.fetchSemanticsNode().boundsInRoot
        val density = rule.density
        assertTrue(clipped.width > 0f && clipped.height > 0f)
        assertEquals(density.run { (unclipped.right - unclipped.left).toPx() }, clipped.width, 1f)
        assertEquals(density.run { (unclipped.bottom - unclipped.top).toPx() }, clipped.height, 1f)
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
        const val HOST = "web.example.es"
        const val OPEN = "external-app-open"
        const val WEB = "external-app-web"
        const val CANCEL = "external-app-cancel"
    }
}
