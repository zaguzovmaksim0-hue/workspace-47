package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.ui.NativeAfirmaFallbackDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave23FallbackActionInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun compactDialogActionsAreReachableAndBackNeverHandsOff() {
        val original = shell("settings get system font_scale").trim()
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var originalScale = 1f
            scenario.onActivity { originalScale = original.toFloatOrNull() ?: it.resources.configuration.fontScale }
            var primary: Throwable? = null
            try {
                shell("settings put system font_scale 2.0")
                assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0f)
                awaitFontScale(scenario, 2f)
                exerciseDialog(scenario)
            } catch (failure: Throwable) {
                primary = failure
                throw failure
            } finally {
                try {
                    shell(if (original == "null") "settings delete system font_scale"
                        else "settings put system font_scale $original")
                    val restored = shell("settings get system font_scale").trim()
                    if (original == "null") assertEquals("null", restored)
                    else assertEquals(original.toFloat(), restored.toFloat(), 0f)
                    awaitFontScale(scenario, originalScale)
                } catch (failure: Throwable) {
                    if (primary == null) throw failure
                    if (primary !== failure) primary.addSuppressed(failure)
                }
            }
        }
    }

    private fun awaitFontScale(scenario: ActivityScenario<ComponentActivity>, expected: Float) {
        rule.waitUntil(timeoutMillis = 25_000L) {
            var ready = false
            scenario.onActivity { ready = kotlin.math.abs(it.resources.configuration.fontScale - expected) < 0.01f }
            ready
        }
    }

    private fun exerciseDialog(scenario: ActivityScenario<ComponentActivity>) {
        val pending = mutableStateOf<AfirmaFallbackPrompt?>(null)
        val events = mutableListOf<String>()
        val reason = "protocol_version"
        lateinit var activity: ComponentActivity
        scenario.onActivity {
            activity = it
            assertEquals(2f, it.resources.configuration.fontScale, 0f)
            it.setContent {
                JuntaFirmaTheme {
                    pending.value?.let { prompt ->
                        NativeAfirmaFallbackDialog(
                            prompt = prompt,
                            onClose = { events += "close"; pending.value = null },
                            onOpenOfficial = { events += "official"; pending.value = null },
                            modifier = Modifier.widthIn(max = 320.dp),
                        )
                    }
                }
            }
        }
        val primary = rule.onNodeWithTag("wave23-fallback-primary")
        val secondary = rule.onNodeWithTag("wave23-fallback-secondary")
        val diagnostic = rule.onNodeWithText(activity.getString(R.string.native_afirma_reason, reason))
        rule.runOnIdle { pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = reason) }
        primary.assertIsDisplayed().assertHasClickAction().assertTextEquals(activity.getString(R.string.native_afirma_official))
        secondary.assertIsDisplayed().assertHasClickAction().assertTextEquals(activity.getString(R.string.native_afirma_close))
        val primaryBounds = primary.fetchSemanticsNode().boundsInRoot
        val secondaryBounds = secondary.fetchSemanticsNode().boundsInRoot
        assertTrue(primaryBounds.bottom <= secondaryBounds.top)
        diagnostic.assertDoesNotExist()
        rule.onNodeWithTag("wave13-afirma-details-toggle").performScrollTo().performClick()
        diagnostic.performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }

        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        primary.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("close"), events) }

        rule.runOnIdle { pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = reason) }
        diagnostic.assertDoesNotExist()
        secondary.assertIsDisplayed().performClick()
        primary.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("close", "close"), events) }

        rule.runOnIdle {
            pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = "native_operation_unavailable")
        }
        primary.assertIsDisplayed().assertTextEquals(activity.getString(R.string.native_afirma_close))
        secondary.assertIsDisplayed().assertTextEquals(activity.getString(R.string.native_afirma_official)).performClick()
        primary.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("close", "close", "official"), events) }

        rule.runOnIdle { pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = reason) }
        primary.assertIsDisplayed().performClick()
        primary.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("close", "close", "official", "official"), events) }

        rule.runOnIdle { pending.value = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = true, reason = reason) }
        secondary.assertDoesNotExist()
        primary.assertIsDisplayed().assertTextEquals(activity.getString(R.string.native_afirma_close)).performClick()
        rule.runOnIdle { assertEquals(listOf("close", "close", "official", "official", "close"), events) }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
}
