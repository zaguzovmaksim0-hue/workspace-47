package dev.junta.firmamobile

import android.app.LocaleManager
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.ui.NativeAfirmaFallbackDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual dialog with local callbacks only; no portal or external app is launched. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36FallbackSubmissionClarityInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val localeManager = checkNotNull(context.getSystemService(LocaleManager::class.java))

    @Test
    fun guidanceAndActionsInEveryLocaleAtBothFontScales() {
        val originalLocales = localeManager.applicationLocales
        val originalFont = shell("settings get system font_scale").trim()
        check(originalFont == "null" || originalFont.toFloatOrNull()?.isFinite() == true)
        lateinit var originalLanguage: String
        var originalWidth = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                originalLanguage = config.locales[0].language
                originalWidth = config.screenWidthDp
            }
        }
        val originalScale = originalFont.toFloatOrNull() ?: 1f
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            shell("wm size 320x900")
            assertEquals("160", overrideValue("wm density", "Override density", Regex("[0-9]+")))
            assertEquals("320x900", overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            exerciseLocales()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            restoreAll(primary, listOf(
                {
                    localeManager.applicationLocales = originalLocales
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        localeManager.applicationLocales.toLanguageTags() == originalLocales.toLanguageTags()
                    }
                    assertEquals(originalLocales.toLanguageTags(), localeManager.applicationLocales.toLanguageTags())
                },
                {
                    shell(if (originalFont == "null") "settings delete system font_scale"
                        else "settings put system font_scale $originalFont")
                    val restored = shell("settings get system font_scale").trim()
                    if (originalFont == "null") assertEquals("null", restored)
                    else assertEquals(originalFont.toFloat(), restored.toFloat(), 0f)
                },
                {
                    shell("wm size ${originalSize ?: "reset"}")
                    assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
                },
                {
                    shell("wm density ${originalDensity ?: "reset"}")
                    assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
                },
                {
                    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                        awaitActivityConfiguration(scenario, originalLanguage, originalScale, originalWidth)
                    }
                },
            ))
        }
    }

    private fun exerciseLocales() {
        val fonts = InstrumentedFontMatrix { shell("settings put system font_scale $it") }
        for ((language, copy) in expectedCopy) {
            val locales = LocaleList.forLanguageTags(language)
            localeManager.applicationLocales = locales
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                localeManager.applicationLocales.toLanguageTags() == locales.toLanguageTags()
            }
            assertEquals(locales.toLanguageTags(), localeManager.applicationLocales.toLanguageTags())
            fonts.visitBoth { scale ->
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                // On API 36 an inactive application context can retain an old fontScale until an Activity launches.
                for (case in Case.entries) {
                    exercise(language, scale, copy, case)
                }
            }
        }
    }

    private fun awaitActivityConfiguration(
        scenario: ActivityScenario<ComponentActivity>,
        language: String,
        scale: Float,
        width: Int,
    ) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var ready = false
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                ready = config.locales[0].language == language &&
                    abs(config.fontScale - scale) < 0.01f &&
                    config.screenWidthDp == width
            }
            ready
        }
    }

    private fun exercise(language: String, scale: Float, copy: Copy, case: Case) {
        val pending = mutableStateOf<AfirmaFallbackPrompt?>(null)
        val events = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitActivityConfiguration(scenario, language, scale, WIDTH)
            lateinit var close: String
            lateinit var official: String
            val guidance = copy.guidance(case)
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                assertEquals(language, config.locales[0].language)
                assertEquals(scale, config.fontScale, 0.01f)
                assertEquals(WIDTH, config.screenWidthDp)
                assertEquals(guidance, activity.getString(case.resource))
                close = activity.getString(R.string.native_afirma_close)
                official = activity.getString(R.string.native_afirma_official)
                activity.setContent {
                    JuntaFirmaTheme {
                        pending.value?.let { prompt ->
                            NativeAfirmaFallbackDialog(
                                prompt = prompt,
                                onClose = { events += CLOSE; pending.value = null },
                                onOpenOfficial = { events += OFFICIAL; pending.value = null },
                                modifier = Modifier.widthIn(max = WIDTH.dp),
                            )
                        }
                    }
                }
            }
            fun show() = rule.runOnIdle {
                pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = case == Case.INVALID,
                    reason = case.reason)
            }
            show()
            assertGuidance(copy, case)
            assertActions(case, close, official)
            rule.runOnIdle { assertTrue(events.isEmpty()) }
            awaitFocusedDialog(scenario)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var dismissed = false
                scenario.onActivity { activity ->
                    dismissed = events == listOf(CLOSE) && pending.value == null &&
                        activity.window.decorView.hasWindowFocus()
                }
                dismissed
            }
            rule.waitForIdle()
            rule.onNodeWithTag(PRIMARY).assertDoesNotExist()
            rule.runOnIdle { assertEquals(listOf(CLOSE), events) }
            show()
            rule.onNodeWithTag(PRIMARY).assertIsDisplayed().performClick()
            rule.onNodeWithTag(PRIMARY).assertDoesNotExist()
            rule.runOnIdle { assertEquals(listOf(CLOSE, case.primary), events) }
            case.secondary?.let { secondary ->
                show()
                rule.onNodeWithTag(SECONDARY).assertIsDisplayed().performClick()
                rule.onNodeWithTag(PRIMARY).assertDoesNotExist()
                rule.runOnIdle { assertEquals(listOf(CLOSE, case.primary, secondary), events) }
            }
        }
    }

    private fun awaitFocusedDialog(scenario: ActivityScenario<ComponentActivity>) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var focused = false
            scenario.onActivity { activity ->
                focused = WindowInspector.getGlobalWindowViews().any {
                    it !== activity.window.decorView && it.isShown && it.hasWindowFocus()
                }
            }
            focused
        }
    }

    private fun assertGuidance(copy: Copy, case: Case) {
        for (other in Case.entries.filter { it != case }) {
            rule.onNodeWithText(copy.guidance(other), useUnmergedTree = true).assertDoesNotExist()
        }
        val expected = copy.guidance(case)
        val node = rule.onNodeWithText(expected, useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertEquals("Guidance must expose one text layout", 1, layouts.size)
        val layout = layouts.single()
        assertEquals(expected, layout.layoutInput.text.text)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        assertEquals(expected.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized guidance: $expected", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $expected", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $expected", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $expected", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $expected", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
    }

    private fun assertActions(case: Case, close: String, official: String) {
        val primary = rule.onNodeWithTag(PRIMARY).assertIsDisplayed().assert(hasClickAction())
        primary.assertTextEquals(if (case.primary == CLOSE) close else official)
        val secondary = rule.onNodeWithTag(SECONDARY)
        if (case.secondary == null) {
            secondary.assertDoesNotExist()
            rule.onNodeWithText(official, useUnmergedTree = true).assertDoesNotExist()
        } else {
            secondary.assertIsDisplayed().assert(hasClickAction())
                .assertTextEquals(if (case.secondary == CLOSE) close else official)
            val first = primary.fetchSemanticsNode().boundsInRoot
            val second = secondary.fetchSemanticsNode().boundsInRoot
            assertTrue(first.bottom <= second.top)
        }
    }

    // Every restoration runs even when another fails; never replace the original test failure.
    private fun restoreAll(primary: Throwable?, actions: List<() -> Unit>) {
        var failure = primary
        for (action in actions) {
            try {
                action()
            } catch (restoreFailure: Throwable) {
                if (failure == null) failure = restoreFailure
                else if (failure !== restoreFailure) failure.addSuppressed(restoreFailure)
            }
        }
        if (primary == null) failure?.let { throw it }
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

    private enum class Case(
        val reason: String,
        val resource: Int,
        val primary: String,
        val secondary: String?,
    ) {
        INVALID("invalid_base64", R.string.wave23_fallback_retry_invalid, CLOSE, null),
        UNSUPPORTED("protocol_version", R.string.wave23_fallback_try_official, OFFICIAL, CLOSE),
        NATIVE_UNAVAILABLE("native_operation_unavailable", R.string.wave23_fallback_retry_native, CLOSE, OFFICIAL),
    }

    private data class Copy(val common: String, val invalid: String, val native: String, val unsupported: String) {
        fun guidance(case: Case): String = common + " " + when (case) {
            Case.INVALID -> invalid
            Case.UNSUPPORTED -> unsupported
            Case.NATIVE_UNAVAILABLE -> native
        }
    }

    // Independent, exact citizen-facing expectations (not resolved from the strings under test).
    private val expectedCopy = mapOf(
        "es" to Copy(
            "Este intento no se ha completado aquí. Vuelve al portal y comprueba el estado del trámite o " +
            "el justificante antes de repetirlo.",
            "Si necesitas repetirlo, inicia una nueva solicitud en el portal.",
            "Si necesitas repetirlo, puedes hacerlo en el portal o probar la app oficial AutoFirma si " +
            "está disponible.",
            "Si necesitas repetirlo, puedes probar la app oficial AutoFirma si está disponible.",
        ),
        "en" to Copy(
            "This attempt was not completed here. Return to the portal and check the status of your " +
            "procedure or the receipt before trying again.",
            "If you need to try again, start a new request on the portal.",
            "If you need to try again, use the portal or try the official AutoFirma app if available.",
            "If you need to try again, you can try the official AutoFirma app if available.",
        ),
        "ca" to Copy(
            "Aquest intent no s’ha completat aquí. Torna al portal i comprova l’estat del tràmit o el " +
            "justificant abans de repetir-lo.",
            "Si cal repetir-lo, inicia una nova sol·licitud al portal.",
            "Si cal repetir-lo, pots fer-ho al portal o provar l’app oficial AutoFirma si està " +
            "disponible.",
            "Si cal repetir-lo, pots provar l’app oficial AutoFirma si està disponible.",
        ),
        "eu" to Copy(
            "Saio hau ez da hemen osatu. Itzuli atarira eta egiaztatu izapidearen egoera edo " +
            "egiaztagiria berriro saiatu aurretik.",
            "Berriro saiatu behar baduzu, hasi eskaera berri bat atarian.",
            "Berriro saiatu behar baduzu, egin atarian edo probatu AutoFirma aplikazio ofiziala, " +
            "erabilgarri badago.",
            "Berriro saiatu behar baduzu, AutoFirma aplikazio ofiziala proba dezakezu, erabilgarri " +
            "badago.",
        ),
        "gl" to Copy(
            "Este intento non se completou aquí. Volve ao portal e comproba o estado do trámite ou o " +
            "xustificante antes de repetilo.",
            "Se precisas repetilo, inicia unha nova solicitude no portal.",
            "Se precisas repetilo, podes facelo no portal ou probar a aplicación oficial AutoFirma se " +
            "está dispoñible.",
            "Se precisas repetilo, podes probar a aplicación oficial AutoFirma se está dispoñible.",
        ),
    )

    private companion object {
        const val WIDTH = 320
        const val TIMEOUT = 30_000L
        const val PRIMARY = "wave23-fallback-primary"
        const val SECONDARY = "wave23-fallback-secondary"
        const val CLOSE = "close"
        const val OFFICIAL = "official"
    }
}
