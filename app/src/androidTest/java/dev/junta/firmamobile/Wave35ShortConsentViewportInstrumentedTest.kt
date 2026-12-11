package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.consentActionModifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave35ShortConsentViewportInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun wideShortLandscapeAtNormalScale() = exerciseLocales(640, 320, 1f, true)

    @Test fun narrowShortWindowAtDoubleScale() = exerciseLocales(320, 480, 2f, false)

    private fun exerciseLocales(width: Int, height: Int, scale: Float, landscape: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val localeManager = context.getSystemService(LocaleManager::class.java)!!
        val originalLocales = localeManager.applicationLocales
        val previousFont = shell("settings get system font_scale").trim()
        val originalScale = previousFont.toFloatOrNull() ?: 1f
        check(previousFont == "null" || previousFont.toFloatOrNull()?.isFinite() == true)

        // Nested restoration scopes ensure both settings are restored even if the
        // test or the first restoration fails; the original exception wins.
        withRestoration({
            localeManager.applicationLocales = originalLocales
            assertEquals(originalLocales, localeManager.applicationLocales)
        }) {
            withRestoration({
                shell(if (previousFont == "null") "settings delete system font_scale"
                    else "settings put system font_scale $previousFont")
                val restored = shell("settings get system font_scale").trim()
                if (previousFont == "null") assertEquals("null", restored)
                else assertEquals(previousFont.toFloat(), restored.toFloat(), 0f)
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    rule.waitUntil(timeoutMillis = 30_000L) {
                        var restoredScale = false
                        scenario.onActivity {
                            restoredScale =
                                kotlin.math.abs(it.resources.configuration.fontScale - originalScale) < 0.01f
                        }
                        restoredScale
                    }
                }
            }) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0.01f)
                for (language in listOf("es", "en", "ca", "eu", "gl")) {
                    val requested = LocaleList.forLanguageTags(language)
                    localeManager.applicationLocales = requested
                    assertEquals(requested, localeManager.applicationLocales)
                    exerciseWindow(width, height, scale, landscape, language)
                }
            }
        }
    }

    private fun withRestoration(restore: () -> Unit, action: () -> Unit) {
        var primary: Throwable? = null
        try {
            action()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                restore()
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private fun exerciseWindow(width: Int, height: Int, scale: Float, landscape: Boolean, language: String) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
                else Configuration.ORIENTATION_PORTRAIT
            scenario.onActivity {
                it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            rule.waitUntil(timeoutMillis = 25_000L) {
                var ready = false
                scenario.onActivity {
                    val configuration = it.resources.configuration
                    ready = configuration.orientation == orientation &&
                        kotlin.math.abs(configuration.fontScale - scale) < 0.01f &&
                        configuration.locales[0].language == language
                }
                ready
            }
            val visible = mutableStateOf(true)
            var cancelled = 0
            var confirmed = 0
            lateinit var confirmLabel: String
            lateinit var cancelLabel: String
            scenario.onActivity { activity ->
                confirmLabel = activity.getString(R.string.interactive_tls_confirm)
                cancelLabel = activity.getString(R.string.cancel)
                activity.setContent {
                    val configuration = Configuration(LocalConfiguration.current).apply {
                        screenWidthDp = width
                        screenHeightDp = height
                    }
                    CompositionLocalProvider(LocalConfiguration provides configuration) {
                        MaterialTheme {
                            if (visible.value) {
                                val heading = stringResource(R.string.interactive_tls_title)
                                AccessibleConsentDialog(
                                    modifier = Modifier.width(width.dp).height(height.dp).testTag(DIALOG),
                                    properties = DialogProperties(usePlatformDefaultWidth = false),
                                    onDismissRequest = { cancelled++; visible.value = false },
                                    title = {
                                        Text(
                                            List(8) { heading }.joinToString(" "),
                                            Modifier.testTag(HEADING),
                                        )
                                    },
                                    text = {
                                        Column {
                                            repeat(20) { Text(heading + " — " + confirmLabel) }
                                            Text(heading, Modifier.testTag(END))
                                        }
                                    },
                                    confirmButton = {
                                        Button(
                                            onClick = { confirmed++; visible.value = false },
                                            modifier = consentActionModifier(Modifier.testTag(CONFIRM)),
                                        ) { ConsentActionLabel(stringResource(R.string.interactive_tls_confirm)) }
                                    },
                                    dismissButton = {
                                        TextButton(
                                            onClick = { cancelled++; visible.value = false },
                                            modifier = consentActionModifier(Modifier.testTag(CANCEL)),
                                        ) { ConsentActionLabel(stringResource(R.string.cancel)) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            rule.waitForIdle()
            verifyReviewAndActions(width, height, scale, confirmLabel, cancelLabel)
            rule.runOnIdle {
                assertEquals(0, cancelled)
                assertEquals(0, confirmed)
            }

            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(1, cancelled)
                assertEquals(0, confirmed)
                visible.value = true
            }
            rule.onNodeWithTag(CANCEL).assertIsDisplayed().performTouchInput { click() }
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(2, cancelled)
                assertEquals(0, confirmed)
                visible.value = true
            }
            rule.onNodeWithTag(CONFIRM).assertIsDisplayed().performTouchInput { click() }
            rule.onNodeWithTag(DIALOG).assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(2, cancelled)
                assertEquals(1, confirmed)
            }
        }
    }

    private fun verifyReviewAndActions(width: Int, height: Int, scale: Float, confirm: String, cancel: String) {
        val viewport = rule.onNodeWithTag(DIALOG).fetchSemanticsNode().boundsInRoot
        val heading = rule.onNodeWithTag(HEADING, useUnmergedTree = true)
        val end = rule.onNodeWithTag(END, useUnmergedTree = true)
        assertEquals(scale, heading.fetchSemanticsNode().layoutInfo.density.fontScale, 0.01f)
        assertTrue(viewport.height <= rule.density.run { height.dp.toPx() } + 1f)
        assertTrue(viewport.width <= rule.density.run { width.dp.toPx() } + 1f)
        assertTrue(viewport.width >= rule.density.run { (if (width == 640) 480 else 280).dp.toPx() } - 1f)
        heading.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()))
        end.assert(hasAnyAncestor(hasScrollAction()))
        assertFullText(heading)
        verifyActions(confirm, cancel)
        val beforeConfirm = rule.onNodeWithTag(CONFIRM).fetchSemanticsNode().boundsInRoot
        val beforeCancel = rule.onNodeWithTag(CANCEL).fetchSemanticsNode().boundsInRoot
        end.performScrollTo().assertIsDisplayed()
        heading.assertIsNotDisplayed()
        assertFullText(end)
        assertTrue(end.fetchSemanticsNode().boundsInRoot.bottom <= minOf(beforeConfirm.top, beforeCancel.top))
        verifyActions(confirm, cancel)
        assertEquals(beforeConfirm, rule.onNodeWithTag(CONFIRM).fetchSemanticsNode().boundsInRoot)
        assertEquals(beforeCancel, rule.onNodeWithTag(CANCEL).fetchSemanticsNode().boundsInRoot)
    }

    private fun verifyActions(confirm: String, cancel: String) {
        val dialog = rule.onNodeWithTag(DIALOG).fetchSemanticsNode().boundsInRoot
        for ((tag, label) in listOf(CONFIRM to confirm, CANCEL to cancel)) {
            val action = rule.onNodeWithTag(tag)
            action.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val bounds = action.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= dialog.left && bounds.right <= dialog.right)
            assertTrue(bounds.top >= dialog.top && bounds.bottom <= dialog.bottom)
            val labelNode = rule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            val layout = assertFullText(labelNode)
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
            val labelBounds = labelNode.fetchSemanticsNode().boundsInRoot
            assertEquals(layout.size.width.toFloat(), labelBounds.width, 2f)
            assertEquals(layout.size.height.toFloat(), labelBounds.height, 2f)
        }
        val a = rule.onNodeWithTag(CONFIRM).fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag(CANCEL).fetchSemanticsNode().boundsInRoot
        assertTrue(a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
    }

    private fun assertFullText(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        // Assert actual coverage and bounds, including ellipsis and vertical clipping.
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $text (${layout.getLineLeft(line)})", layout.getLineLeft(line) >= -2f)
            assertTrue(
                "Clipped right: $text (${layout.getLineRight(line)} > ${layout.size.width})",
                layout.getLineRight(line) <= layout.size.width + 2f,
            )
            assertTrue("Clipped top: $text (${layout.getLineTop(line)})", layout.getLineTop(line) >= -2f)
            assertTrue(
                "Clipped bottom: $text (${layout.getLineBottom(line)} > ${layout.size.height})",
                layout.getLineBottom(line) <= layout.size.height + 2f,
            )
        }
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
        return layout
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private companion object {
        const val DIALOG = "wave35-consent-dialog"
        const val HEADING = "wave35-consent-heading"
        const val END = "wave35-consent-end"
        const val CONFIRM = "wave35-consent-confirm"
        const val CANCEL = "wave35-consent-cancel"
    }
}
