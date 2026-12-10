package dev.junta.firmamobile

import android.app.LocaleManager
import android.net.Uri
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.ui.AfirmaSaveDestination
import dev.junta.firmamobile.ui.AfirmaSavePickerNotice
import dev.junta.firmamobile.ui.NativeAfirmaSaveFlow
import dev.junta.firmamobile.ui.SavePickerLedger
import java.io.OutputStream
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real configuration and dialog windows; no document provider, portal or external picker. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave33InterruptedSaveNoticeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun interruptedNoticeAcrossLocalesAndRealFontScales() {
        val locales = checkNotNull(context.getSystemService(LocaleManager::class.java))
        val oldLocales = locales.applicationLocales
        val oldScale = shell("settings get system font_scale").trim()
        val oldConfigScale = context.resources.configuration.fontScale
        val oldSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val oldDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (language in listOf("es", "en", "ca", "eu", "gl")) {
                val selected = LocaleList.forLanguageTags(language)
                instrumentation.runOnMainSync { locales.applicationLocales = selected }
                rule.waitUntil(TIMEOUT) { locales.applicationLocales == selected }
                assertEquals(selected, locales.applicationLocales)
                for (scale in listOf(1f, 2f)) {
                    shell("settings put system font_scale $scale")
                    assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                    for (named in listOf(false, true)) {
                        exercise(language, scale, named)
                    }
                }
            }
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            finishCleanup(
                primary,
                { instrumentation.runOnMainSync { locales.applicationLocales = oldLocales } },
                {
                    shell(if (oldScale == "null") "settings delete system font_scale"
                        else "settings put system font_scale $oldScale")
                },
                { shell("wm size ${oldSize ?: "reset"}") },
                { shell("wm density ${oldDensity ?: "reset"}") },
                {
                    rule.waitUntil(TIMEOUT) { locales.applicationLocales == oldLocales }
                    assertEquals(oldLocales, locales.applicationLocales)
                },
                {
                    rule.waitUntil(TIMEOUT) {
                        val config = context.resources.configuration
                        config.fontScale == oldConfigScale
                    }
                },
                { assertEquals(oldScale, shell("settings get system font_scale").trim()) },
                { assertEquals(oldSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))) },
                { assertEquals(oldDensity, overrideValue("wm density", "Override density", Regex("[0-9]+"))) },
            )
        }
    }

    // Attempt every restore and readback, preserving the original test failure if present.
    private fun finishCleanup(primary: Throwable?, vararg actions: () -> Unit) {
        var first = primary
        for (action in actions) {
            try {
                action()
            } catch (failure: Throwable) {
                if (first == null) first = failure
                else if (first !== failure) first.addSuppressed(failure)
            }
        }
        if (primary == null) first?.let { throw it }
    }

    private fun exercise(language: String, scale: Float, named: Boolean) {
        val fixture = RecoveryFixture()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            // Application Resources can lag app-locale changes without a live Activity.
            // Wait for the actual window's resources before installing the fixture.
            rule.waitUntil(TIMEOUT) {
                var ready = false
                scenario.onActivity {
                    val config = it.resources.configuration
                    ready = config.locales[0].language == language &&
                        config.fontScale == scale && config.screenWidthDp == 320
                }
                ready
            }
            lateinit var title: String
            lateinit var warning: String
            lateinit var selected: String
            lateinit var close: String
            lateinit var saved: String
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                assertEquals(language, config.locales[0].language)
                assertEquals(scale, config.fontScale, 0f)
                assertEquals(320, config.screenWidthDp)
                title = activity.getString(R.string.document_download_title)
                warning = activity.getString(R.string.afirma_save_interrupted)
                selected = if (named) activity.getString(R.string.afirma_save_selected_name, LONG_NAME)
                    else activity.getString(R.string.afirma_save_selected_name_unavailable)
                close = activity.getString(R.string.close)
                saved = activity.getString(R.string.wave19_save_saved)
                fixture.seed(named)
                activity.setContent { MaterialTheme { AfirmaSavePickerNotice(fixture.ledger) } }
            }
            assertNotice(title, warning, selected, close, saved, named && scale == 2f)
            rule.onNodeWithTag(CLOSE).performClick()
            assertDismissed(fixture, warning)
            rule.runOnIdle { fixture.seed(named) }
            assertNotice(title, warning, selected, close, saved, named && scale == 2f)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitUntil(TIMEOUT) {
                rule.onAllNodesWithTag(CLOSE).fetchSemanticsNodes().isEmpty()
            }
            rule.waitForIdle()
            assertDismissed(fixture, warning)
        }
    }

    private fun assertNotice(
        title: String, warning: String, selected: String, close: String, saved: String, mustScroll: Boolean,
    ) {
        assertReadable(title)
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onNode(hasText(title) and (heading or hasAnyAncestor(heading)), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(warning, useUnmergedTree = true).performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertReadable(warning)
        assertReadable(selected)
        // Scroll to the end even when a single long text exceeds the viewport.
        val scroll = rule.onNode(hasScrollAction(), useUnmergedTree = true)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        if (mustScroll) assertTrue("Expected overflow requiring scrolling", range.maxValue() > 0f)
        assertEquals(range.maxValue(), range.value(), 1f)
        val button = rule.onNodeWithTag(CLOSE).assertIsDisplayed().assertIsEnabled()
        val bounds = button.getUnclippedBoundsInRoot()
        assertTrue(bounds.height >= 48.dp && bounds.width >= 48.dp)
        val body = rule.onNodeWithText(warning, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(body.left.value, bounds.left.value, 1f)
        assertEquals(body.right.value, bounds.right.value, 1f)
        val visible = button.fetchSemanticsNode().boundsInRoot
        assertEquals(rule.density.run { bounds.height.toPx() }, visible.height, 1f)
        assertEquals(rule.density.run { bounds.width.toPx() }, visible.width, 1f)
        assertReadable(close, scrollTo = false)
        rule.onNodeWithText(saved).assertDoesNotExist()
    }

    private fun assertReadable(text: String, scrollTo: Boolean = true) {
        val node = rule.onNodeWithText(text, useUnmergedTree = true)
        if (scrollTo) node.performScrollTo()
        node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Missing layout for $text", layouts.isNotEmpty())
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

    private fun assertDismissed(fixture: RecoveryFixture, warning: String) {
        rule.onNodeWithTag(CLOSE).assertDoesNotExist()
        rule.onNodeWithText(warning).assertDoesNotExist()
        rule.runOnIdle {
            assertNull(fixture.marker.value)
            assertNull(fixture.ledger.selectedName)
            assertFalse(fixture.ledger.busy)
            // A late result must not reopen the warning or start a write/reply.
            fixture.ledger.deliver(Uri.parse("content://fixture/late"))
            fixture.flow.tick()
            assertNull(fixture.marker.value)
            assertNull(fixture.flow.pending)
            assertEquals(0, fixture.providerCalls)
            assertEquals(0, fixture.replies)
        }
    }

    private class RecoveryFixture {
        val marker = mutableStateOf<String?>(null)
        val ledger = SavePickerLedger(marker)
        var providerCalls = 0
        var replies = 0
        val flow = NativeAfirmaSaveFlow(
            CoroutineScope(Dispatchers.Main.immediate),
            object : AfirmaSaveDestination {
                override fun displayName(uri: Uri): String {
                    providerCalls++
                    error("Unexpected provider query")
                }

                override fun open(uri: Uri): OutputStream {
                    providerCalls++
                    error("Unexpected write")
                }
            },
            ledger,
            { error("Unexpected automatic retry") },
        ) { true }

        fun seed(named: Boolean) {
            if (named) {
                // A detached in-process owner can retain only its transient selected name.
                val endpoint = URI("https://portal.example.invalid/storage")
                val request = AfirmaSaveInvocation(
                    AfirmaSaveDetails.create("https://portal.example.invalid", endpoint, mapOf(
                        "filename" to "receipt.pdf",
                    )), "synthetic-id", endpoint, byteArrayOf(42), AfirmaSaveProtocol.LEGACY,
                )
                assertTrue(flow.offer(request, { true }) {
                    replies++
                    AfirmaResultTransport { _, _, _ ->
                        replies++
                        AfirmaDeliveryResult.ACKNOWLEDGED
                    }
                })
                checkNotNull(flow.beginPicker(checkNotNull(flow.pending)))
                ledger.received()
                ledger.rememberSelection(flow, LONG_NAME)
                flow.invalidate()
                assertEquals(LONG_NAME, ledger.selectedName)
            } else {
                // Process-death restoration contains only the opaque marker.
                ledger.restore("write:00000000-0000-0000-0000-000000000001")
                assertNull(ledger.selectedName)
            }
            assertTrue(ledger.interrupted)
            assertNull(flow.pending)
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
        const val CLOSE = "afirma-save-interrupted-close"
        val LONG_NAME = "receipt_" + "synthetic_selected_document_".repeat(4) + "2026.pdf"
    }
}
