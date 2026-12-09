package dev.junta.firmamobile

import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.BrowserPopupHeader
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Real measured header, independently of the emulator's native screen width and locale. */
@RunWith(Parameterized::class)
class Wave25PopupHeaderCompactInstrumentedTest(
    private val widthDp: Int,
    private val fontScale: Float,
    private val host: String?,
    private val language: String,
) {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun identityAndCloseFitAndOneTapClosesOnce() {
        val calls = AtomicInteger()
        val effectiveDensity = AtomicReference<Float>()
        lateinit var title: String
        lateinit var label: String
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val config = Configuration(activity.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(language))
                    screenWidthDp = widthDp
                    this.fontScale = this@Wave25PopupHeaderCompactInstrumentedTest.fontScale
                }
                val localized = activity.createConfigurationContext(config)
                val resources = localized.resources
                title = localized.getString(R.string.browser_popup_title)
                label = localized.getString(R.string.browser_popup_close)
                activity.setContent {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val availableWidth = maxWidth
                        val actualDensity = LocalDensity.current.density
                        // Fit even a logical 600dp viewport on a narrower test device.
                        val pixels = availableWidth.value * actualDensity
                        val fittingDensity = minOf(actualDensity, (pixels - 1f) / widthDp)
                        // Quarter-step density keeps the 400dp boundary and 8dp padding
                        // exactly representable in pixels on ordinary test devices.
                        val density = (floor(fittingDensity * 4f) / 4f)
                            .takeIf { it >= 0.75f } ?: fittingDensity
                        SideEffect { effectiveDensity.set(density) }
                        CompositionLocalProvider(
                            LocalConfiguration provides config,
                            LocalContext provides localized,
                            LocalResources provides resources,
                            LocalDensity provides Density(density, fontScale),
                        ) {
                            MaterialTheme {
                                Box(Modifier.width(widthDp.dp)) {
                                    BrowserPopupHeader(host, onClose = { calls.incrementAndGet() })
                                }
                            }
                        }
                    }
                }
            }
            assertEquals(
                when (language) {
                    "es" -> "Volver a la página anterior"
                    "gl" -> "Volver á páxina anterior"
                    "en" -> "Return to the previous page"
                    "ca" -> "Torna a la pàgina anterior"
                    "eu" -> "Itzuli aurreko orrira"
                    else -> error("Unexpected test locale: $language")
                },
                label,
            )
            val header = rule.onNodeWithTag("browser-popup-header").assertIsDisplayed()
            val close = rule.onNodeWithTag("browser-popup-close").assertIsDisplayed().assertHasClickAction()
            val headerBounds = visibleBounds(header)
            val closeBounds = visibleBounds(close)
            val density = effectiveDensity.get()
            val tolerance = 2f
            assertEquals(widthDp * density, headerBounds.width, tolerance)
            assertTrue(closeBounds.width + tolerance >= 48f * density)
            assertTrue(closeBounds.height + tolerance >= 48f * density)
            assertContained(headerBounds, closeBounds)

            val titleBounds = assertVisibleText(title, headerBounds)
            val labelBounds = assertVisibleText(label, closeBounds)
            assertNoOverlap(titleBounds, closeBounds)
            assertContained(closeBounds, labelBounds)

            val compact = widthDp < 400 || fontScale >= 1.5f
            val expectedHost = host?.takeUnless { it.isBlank() }
            val texts = rule.onAllNodes(
                hasAnyAncestor(hasTestTag("browser-popup-header")) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                useUnmergedTree = true,
            )
            texts.assertCountEquals(if (expectedHost == null) 2 else 3)
            if (expectedHost != null) {
                val domainBounds = assertVisibleText(expectedHost, headerBounds)
                assertNoOverlap(domainBounds, closeBounds)
                assertTrue(domainBounds.top + tolerance >= titleBounds.bottom)
                if (compact) {
                    assertEquals((widthDp - 16) * density, domainBounds.width, tolerance)
                    assertEquals(headerBounds.left + 8 * density, domainBounds.left, tolerance)
                    assertTrue(closeBounds.top + tolerance >= domainBounds.bottom)
                } else {
                    assertTrue(domainBounds.right <= closeBounds.left + tolerance)
                }
            } else if (compact) {
                // No hidden domain line or spacer between the title and the close control.
                assertEquals(titleBounds.bottom, closeBounds.top, tolerance)
            }
            if (compact) {
                assertEquals(headerBounds.right - 8 * density, closeBounds.right, tolerance)
            } else {
                assertEquals(headerBounds.center.y, closeBounds.center.y, tolerance)
                assertTrue(titleBounds.right <= closeBounds.left + tolerance)
            }
            rule.runOnIdle { assertEquals(0, calls.get()) }
            close.performTouchInput { click() }
            rule.runOnIdle { assertEquals(1, calls.get()) }
        }
        // Run the device-wide setting test once, not for every synthetic viewport.
        if (widthDp == 600 && fontScale == 2f && host == SYSTEM_TEST_HOST && language == "es") {
            exerciseSystemFontScales()
        }
    }

    private fun exerciseSystemFontScales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = FONT_SCALE_TIMEOUT) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseNativeHeader(scale)
            }
        } finally {
            if (original == "null") {
                shell("settings delete system font_scale")
                assertEquals("null", shell("settings get system font_scale").trim())
            } else {
                shell("settings put system font_scale $original")
                assertEquals(original.toFloat(), shell("settings get system font_scale").trim().toFloat(), 0f)
            }
            rule.waitUntil(timeoutMillis = FONT_SCALE_TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseNativeHeader(scale: Float) {
        val calls = AtomicInteger()
        val nativeDensity = AtomicReference<Density>()
        lateinit var title: String
        lateinit var label: String
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            rule.waitUntil(timeoutMillis = FONT_SCALE_TIMEOUT) {
                var actual = 0f
                scenario.onActivity { actual = it.resources.configuration.fontScale }
                actual == scale
            }
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                title = activity.getString(R.string.browser_popup_title)
                label = activity.getString(R.string.browser_popup_close)
                // No configuration or density overrides: use the actual Android font scaling.
                activity.setContent {
                    val density = LocalDensity.current
                    SideEffect { nativeDensity.set(density) }
                    MaterialTheme {
                        BrowserPopupHeader(SYSTEM_TEST_HOST, onClose = { calls.incrementAndGet() })
                    }
                }
            }
            val header = rule.onNodeWithTag("browser-popup-header").assertIsDisplayed()
            val close = rule.onNodeWithTag("browser-popup-close").assertIsDisplayed().assertHasClickAction()
            val density = checkNotNull(nativeDensity.get())
            assertEquals(scale, density.fontScale, 0f)
            val headerBounds = visibleBounds(header)
            val closeBounds = visibleBounds(close)
            val titleBounds = assertVisibleText(title, headerBounds)
            val hostBounds = assertVisibleText(SYSTEM_TEST_HOST, headerBounds)
            assertVisibleText(label, closeBounds)
            assertContained(headerBounds, closeBounds)
            assertNoOverlap(titleBounds, closeBounds)
            assertNoOverlap(hostBounds, closeBounds)
            assertTrue(hostBounds.top + 2f >= titleBounds.bottom)
            assertTrue(closeBounds.width + 2f >= 48f * density.density)
            assertTrue(closeBounds.height + 2f >= 48f * density.density)
            if (scale == 2f) {
                // The actual 200% font setting must produce the stacked compact layout.
                val padding = 8f * density.density
                assertEquals(headerBounds.width - 2 * padding, hostBounds.width, 2f)
                assertEquals(headerBounds.left + padding, hostBounds.left, 2f)
                assertEquals(headerBounds.right - padding, closeBounds.right, 2f)
                assertTrue(closeBounds.top + 2f >= hostBounds.bottom)
            }
            rule.runOnIdle { assertEquals(0, calls.get()) }
            close.performTouchInput { click() }
            rule.runOnIdle { assertEquals(1, calls.get()) }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun assertVisibleText(text: String, container: Rect): Rect {
        val node = rule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(layouts))
        }
        assertEquals(1, layouts.size)
        val layout = layouts.single()
        assertFalse(
            "Text overflow: $text (width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight})",
            layout.hasVisualOverflow,
        )
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        val bounds = visibleBounds(node)
        assertEquals(layout.size.width.toFloat(), bounds.width, 2f)
        assertEquals(layout.size.height.toFloat(), bounds.height, 2f)
        assertContained(container, bounds)
        return bounds
    }

    private fun visibleBounds(node: SemanticsNodeInteraction): Rect {
        val semantics = node.fetchSemanticsNode()
        val bounds = semantics.boundsInRoot
        assertEquals(semantics.size.width.toFloat(), bounds.width, 2f)
        assertEquals(semantics.size.height.toFloat(), bounds.height, 2f)
        return bounds
    }

    private fun assertContained(outer: Rect, inner: Rect) {
        assertTrue("Expected $inner inside $outer", inner.left >= outer.left - 2f &&
            inner.top >= outer.top - 2f && inner.right <= outer.right + 2f &&
            inner.bottom <= outer.bottom + 2f)
    }

    private fun assertNoOverlap(first: Rect, second: Rect) {
        assertTrue("Overlapping elements: $first and $second",
            first.right <= second.left + 1f || second.right <= first.left + 1f ||
                first.bottom <= second.top + 1f || second.bottom <= first.top + 1f)
    }

    companion object {
        private const val FONT_SCALE_TIMEOUT = 25_000L
        private const val SYSTEM_TEST_HOST = "sede.agenciatributaria.gob.es"

        @JvmStatic
        @Parameterized.Parameters(name = "{0}dp, font={1}, host={2}, locale={3}")
        fun parameters(): List<Array<Any?>> = listOf(320, 360, 600).flatMap { width ->
            listOf(1f, 2f).flatMap { scale ->
                listOf(null, " ", "clave.gob.es", "pasarela.clave.gob.es", "sede.agenciatributaria.gob.es")
                    .flatMap { host -> listOf("es", "gl").map { locale ->
                        arrayOf<Any?>(width, scale, host, locale)
                    } }
            }
        } + listOf(399, 400, 415, 416).flatMap { width ->
            listOf(1f, 1.5f).flatMap { scale ->
                listOf("es", "gl").map { locale ->
                    arrayOf<Any?>(width, scale, "sede.agenciatributaria.gob.es", locale)
                }
            }
        } + listOf(320, 400, 600).flatMap { width ->
            listOf(1f, 2f).flatMap { scale ->
                listOf("en", "ca", "eu").map { locale ->
                    arrayOf<Any?>(width, scale, SYSTEM_TEST_HOST, locale)
                }
            }
        }
    }
}
