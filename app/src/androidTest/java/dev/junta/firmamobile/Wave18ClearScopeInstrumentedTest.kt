package dev.junta.firmamobile

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.BrowserClearScopeDialog
import dev.junta.firmamobile.ui.BrowserClearScopeMode
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Local synthetic UI only; no browser, certificate, storage or network. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave18ClearScopeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun eachModeBackCancelsAndExplicitConfirmationCallsExactlyOnce() {
        val pending = mutableStateOf<BrowserClearScopeMode?>(null)
        val events = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent {
                    JuntaFirmaTheme {
                        pending.value?.let { mode ->
                            BrowserClearScopeDialog(
                                mode = mode,
                                currentUrl = "https://portal.example/fixture",
                                onDismiss = { events += "cancel:$mode"; pending.value = null },
                                onConfirm = { events += "confirm:$mode"; pending.value = null },
                                currentOriginOnly = true,
                            )
                        }
                    }
                }
            }
            for (mode in BrowserClearScopeMode.entries) {
                val expected = if (mode == BrowserClearScopeMode.ALL_DATA) {
                    activity.getString(R.string.wave18_clear_scope_all)
                } else {
                    activity.getString(R.string.wave18_clear_scope_host, "portal.example")
                }
                rule.runOnIdle { pending.value = mode }
                rule.onNodeWithTag("browser-clear-scope-target").assertTextEquals(expected)
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                rule.waitForIdle()
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
                rule.runOnIdle { assertEquals("cancel:$mode", events.last()) }
                rule.runOnIdle { pending.value = mode }
                val confirm = rule.onNodeWithTag("browser-clear-scope-confirm")
                if (rule.onAllNodes(hasTestTag("browser-clear-scope-scroll")).fetchSemanticsNodes().isNotEmpty()) {
                    confirm.performScrollTo()
                }
                confirm.assertIsDisplayed().performClick()
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
                rule.runOnIdle { assertEquals("confirm:$mode", events.last()) }
            }
            rule.runOnIdle {
                assertEquals(BrowserClearScopeMode.entries.flatMap { listOf("cancel:$it", "confirm:$it") }, events)
            }
        }
    }

    @Test
    fun compactViewportsAtRealNormalFont() = exerciseViewports(1f)

    @Test
    fun compactViewportsAtRealDoubleFont() = exerciseViewports(2f)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun exerciseViewports(scale: Float) {
        val originalScale = shell("settings get system font_scale")
        val originalConfigScale = instrumentation.targetContext.resources.configuration.fontScale
        val originalSize = shell("wm size")
        val originalOverride = originalSize.lineSequence()
            .firstOrNull { it.startsWith("Override size:") }?.substringAfter(':')?.trim()
        val density = instrumentation.targetContext.resources.displayMetrics.density
        check(originalScale.trim() == "null" || originalScale.trim().toFloatOrNull()?.let { it > 0f } == true)
        check(originalOverride == null || originalOverride.matches(Regex("[0-9]+x[0-9]+")))
        try {
            shell("settings put system font_scale $scale")
            assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
            rule.waitUntil(15_000) {
                instrumentation.targetContext.resources.configuration.fontScale == scale
            }
            for (viewport in listOf(Viewport(320, 640, false), Viewport(412, 440, false), Viewport(320, 640, true))) {
                val width = (viewport.width * density).roundToInt()
                val height = (viewport.height * density).roundToInt()
                shell("wm size ${width}x${height}")
                assertTrue(shell("wm size").contains("Override size: ${width}x${height}"))
                exerciseViewport(viewport, scale)
            }
        } finally {
            // Restore both independently even if a viewport or assertion failed.
            try {
                shell(if (originalOverride == null) "wm size reset" else "wm size $originalOverride")
                assertEquals(originalSize, shell("wm size"))
            } finally {
                val restore = originalScale.trim()
                val command = if (restore == "null") "settings delete system font_scale"
                    else "settings put system font_scale $restore"
                shell(command)
                assertEquals("font_scale restoration failed", originalScale, shell("settings get system font_scale"))
                rule.waitUntil(15_000) {
                    instrumentation.targetContext.resources.configuration.fontScale == originalConfigScale
                }
            }
        }
    }

    private fun exerciseViewport(viewport: Viewport, scale: Float) {
        val pending = mutableStateOf<BrowserClearScopeMode?>(null)
        val events = mutableListOf<String>()
        val host = List(3) { "a".repeat(63) }.joinToString(".") + "." + "b".repeat(61)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.requestedOrientation = if (viewport.landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            rule.waitUntil(15_000) {
                var matches = false
                scenario.onActivity {
                    val config = it.resources.configuration
                    val orientation = if (viewport.landscape) Configuration.ORIENTATION_LANDSCAPE
                        else Configuration.ORIENTATION_PORTRAIT
                    val width = if (viewport.landscape) viewport.height else viewport.width
                    val height = if (viewport.landscape) viewport.width else viewport.height
                    matches = config.orientation == orientation && config.fontScale == scale &&
                        config.screenWidthDp in (width - 96)..(width + 2) &&
                        config.screenHeightDp in (height - 96)..(height + 2)
                }
                matches
            }
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent {
                    JuntaFirmaTheme {
                        pending.value?.let { mode ->
                            BrowserClearScopeDialog(
                                mode, "https://$host/private",
                                onDismiss = { events += "cancel:$mode"; pending.value = null },
                                onConfirm = { events += "confirm:$mode" },
                            )
                        }
                    }
                }
            }
            for (mode in BrowserClearScopeMode.entries) {
                rule.runOnIdle { pending.value = mode }
                val scroll = rule.onNodeWithTag("browser-clear-scope-scroll").assert(hasScrollAction())
                assertEquals(scale, scroll.fetchSemanticsNode().layoutInfo.density.fontScale, 0f)
                val title = rule.onNodeWithTag("browser-clear-scope-title")
                val target = rule.onNodeWithTag("browser-clear-scope-target")
                val consequence = rule.onNodeWithTag("browser-clear-scope-consequence")
                val confirm = rule.onNodeWithTag("browser-clear-scope-confirm")
                val cancel = rule.onNodeWithTag("browser-clear-scope-cancel")
                for (node in listOf(title, target, consequence, confirm, cancel)) {
                    node.assert(hasAnyAncestor(hasTestTag("browser-clear-scope-scroll")))
                }
                val expected = if (mode == BrowserClearScopeMode.ALL_DATA) {
                    activity.getString(R.string.wave18_clear_scope_all)
                } else {
                    activity.getString(R.string.wave18_clear_scope_host, host)
                }
                title.performScrollTo().assertIsDisplayed().assertTextEquals(activity.getString(mode.title))
                    .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                rule.onNodeWithText("•").assertDoesNotExist()
                target.performScrollTo().assertIsDisplayed().assertTextEquals(expected)
                consequence.performScrollTo().assertIsDisplayed().assertTextEquals(activity.getString(mode.copy))
                cancel.performScrollTo().assertIsDisplayed()
                cancel.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                confirm.performScrollTo().assertIsDisplayed()
                confirm.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
                rule.runOnIdle { assertEquals("cancel:$mode", events.last()) }

                rule.runOnIdle { pending.value = mode }
                confirm.performScrollTo().assertIsDisplayed()
                val click = requireNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                confirm.performTouchInput { doubleClick() }
                rule.runOnIdle {
                    assertEquals("confirm:$mode", events.last())
                    click()
                    click()
                }
                confirm.assertIsNotEnabled()
                cancel.assertIsNotEnabled()
                rule.runOnIdle {
                    assertEquals("confirm:$mode", events.last())
                    pending.value = null
                }
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
            }
            rule.runOnIdle {
                assertEquals(BrowserClearScopeMode.entries.flatMap { listOf("cancel:$it", "confirm:$it") }, events)
            }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private data class Viewport(val width: Int, val height: Int, val landscape: Boolean)

}
