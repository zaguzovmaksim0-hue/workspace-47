package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.CertificateSelectionConfirmationDialog
import dev.junta.firmamobile.ui.ClientAuthConfirmationDialog
import dev.junta.firmamobile.ui.ClientAuthConsentIdentity
import dev.junta.firmamobile.ui.ClientAuthDialogActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real system configuration and real dialog windows; no network or certificate operations. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave34PortalCertificateConfirmationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val localeManager = instrumentation.targetContext.getSystemService(LocaleManager::class.java)!!

    @Test fun portalActionsInPortrait() = exerciseMatrix(landscape = false)

    @Test fun portalActionsInCompactLandscape() = exerciseMatrix(landscape = true)

    private fun exerciseMatrix(landscape: Boolean) {
        val originalLocales = localeManager.applicationLocales
        val originalScale = shell("settings get system font_scale")
        val context = instrumentation.targetContext
        val windowManager = checkNotNull(context.getSystemService(WindowManager::class.java))
        val originalConfig = Configuration(context.resources.configuration)
        val originalBounds = Rect(windowManager.maximumWindowMetrics.bounds)
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (locale in listOf("es", "en", "ca", "eu", "gl")) {
                val requested = LocaleList.forLanguageTags(locale)
                localeManager.applicationLocales = requested
                rule.waitUntil(timeoutMillis = TIMEOUT) { localeManager.applicationLocales == requested }
                assertEquals(locale, localeManager.applicationLocales.toLanguageTags())
                for (scale in listOf(1f, 2f)) {
                    shell("settings put system font_scale $scale")
                    assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        instrumentation.targetContext.resources.configuration.fontScale == scale
                    }
                    exerciseConfiguration(locale, scale, landscape)
                }
            }
        } finally {
            try {
                localeManager.applicationLocales = originalLocales
                rule.waitUntil(timeoutMillis = TIMEOUT) { localeManager.applicationLocales == originalLocales }
                assertEquals(originalLocales, localeManager.applicationLocales)
            } finally {
                try {
                    shell(if (originalScale == "null") "settings delete system font_scale"
                        else "settings put system font_scale $originalScale")
                    assertEquals(originalScale, shell("settings get system font_scale"))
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
            // A successful wm reset can still leave the next fixture observing a landscape
            // viewport while the launcher rotates back. Wait for the whole original display.
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                val restored = context.resources.configuration
                restored.fontScale == originalConfig.fontScale &&
                    restored.orientation == originalConfig.orientation &&
                    restored.screenWidthDp == originalConfig.screenWidthDp &&
                    restored.screenHeightDp == originalConfig.screenHeightDp &&
                    restored.densityDpi == originalConfig.densityDpi &&
                    windowManager.maximumWindowMetrics.bounds == originalBounds
            }
        }
    }

    private enum class Variant(
        val primaryTag: String,
        val cancelTag: String,
        val primaryLabel: Int,
        val title: Int,
        val primaryEvent: String,
    ) {
        SELECTION("certificate-selection-confirm", "certificate-selection-cancel",
            R.string.certificate_selection_confirm, R.string.certificate_selection_title, "continue"),
        LOCKED("client-auth-confirmation-unlock", "client-auth-confirmation-cancel",
            R.string.interactive_tls_unlock, R.string.interactive_tls_title, "unlock"),
        UNLOCKED("client-auth-confirmation-continue", "client-auth-confirmation-cancel",
            R.string.continue_to_portal, R.string.interactive_tls_title, "continue"),
    }

    private enum class Exit { PRIMARY, CANCEL, BACK }

    private fun exerciseConfiguration(locale: String, scale: Float, landscape: Boolean) {
        val active = mutableStateOf<Variant?>(null)
        val calls = mutableListOf<String>()
        val finish: (String) -> Unit = { event ->
            calls += event
            active.value = null
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
                else Configuration.ORIENTATION_PORTRAIT
            scenario.onActivity {
                it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var ready = false
                scenario.onActivity {
                    val config = it.resources.configuration
                    ready = config.orientation == orientation && config.fontScale == scale &&
                        config.locales[0].language == locale
                }
                ready
            }
            lateinit var labels: Map<Int, String>
            var compact = false
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                assertEquals(locale, config.locales[0].language)
                assertEquals(scale, config.fontScale, 0f)
                assertEquals(orientation, config.orientation)
                if (landscape) {
                    assertTrue(config.screenHeightDp in 1..320)
                    assertTrue(config.screenWidthDp > config.screenHeightDp)
                } else {
                    assertEquals(320, config.screenWidthDp)
                }
                compact = scale >= 1.5f || config.screenWidthDp <= 360
                labels = (Variant.entries.flatMap { listOf(it.primaryLabel, it.title) } + R.string.cancel)
                    .associateWith { activity.getString(it) }
                activity.setContent {
                    MaterialTheme {
                        Box(Modifier.width(config.screenWidthDp.dp).height(config.screenHeightDp.dp)) {
                            when (active.value) {
                                Variant.SELECTION -> CertificateSelectionConfirmationDialog(
                                    HOST, OWNER, "Local fixture", { finish("continue") }, { finish("cancel") },
                                )
                                Variant.LOCKED, Variant.UNLOCKED -> ClientAuthConfirmationDialog(
                                    "Local fixture", HOST,
                                    ClientAuthConsentIdentity(OWNER, if (active.value == Variant.LOCKED) null else "fixture"),
                                    ClientAuthDialogActions(
                                        { finish("continue") }, { finish("unlock") }, { finish("cancel") },
                                    ),
                                )
                                null -> Unit
                            }
                        }
                    }
                }
            }
            for (variant in Variant.entries) {
                for (exit in Exit.entries) {
                    rule.runOnIdle {
                        calls.clear()
                        active.value = variant
                    }
                    verifyDialog(variant, labels, scale, compact)
                    rule.runOnIdle { assertTrue(calls.isEmpty()) }
                    when (exit) {
                        Exit.PRIMARY -> rule.onNodeWithTag(variant.primaryTag).assertIsEnabled()
                            .performTouchInput { click() }
                        Exit.CANCEL -> rule.onNodeWithTag(variant.cancelTag).assertIsEnabled()
                            .performTouchInput { click() }
                        Exit.BACK -> {
                            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                            rule.waitUntil(timeoutMillis = TIMEOUT) {
                                rule.onAllNodesWithTag(variant.primaryTag).fetchSemanticsNodes().isEmpty()
                            }
                            rule.waitForIdle()
                        }
                    }
                    rule.onNodeWithTag(variant.primaryTag).assertDoesNotExist()
                    rule.onNodeWithTag(variant.cancelTag).assertDoesNotExist()
                    rule.runOnIdle {
                        assertEquals(listOf(if (exit == Exit.PRIMARY) variant.primaryEvent else "cancel"), calls)
                    }
                }
            }
        }
    }

    private fun verifyDialog(variant: Variant, labels: Map<Int, String>, scale: Float, compact: Boolean) {
        val title = checkNotNull(labels[variant.title])
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onNode(heading and hasAnyDescendant(hasText(title)), useUnmergedTree = true).assertExists()
        verifyAction(variant.primaryTag, checkNotNull(labels[variant.primaryLabel]), scale)
        verifyAction(variant.cancelTag, checkNotNull(labels[R.string.cancel]), scale)
        val primary = rule.onNodeWithTag(variant.primaryTag).getUnclippedBoundsInRoot()
        val cancel = rule.onNodeWithTag(variant.cancelTag).getUnclippedBoundsInRoot()
        if (compact) {
            assertEquals(primary.left, cancel.left)
            assertEquals(primary.right, cancel.right)
            assertTrue(primary.bottom <= cancel.top)
        }
        if (variant == Variant.LOCKED) rule.onNodeWithTag(Variant.UNLOCKED.primaryTag).assertDoesNotExist()
        if (variant == Variant.UNLOCKED) rule.onNodeWithTag(Variant.LOCKED.primaryTag).assertDoesNotExist()
    }

    private fun verifyAction(tag: String, label: String, scale: Float) {
        val button = rule.onNodeWithTag(tag).assertIsDisplayed().assertHasClickAction().assertIsEnabled()
        val bounds = button.getUnclippedBoundsInRoot()
        assertTrue("Touch target width: $tag", bounds.right - bounds.left >= 48.dp)
        assertTrue("Touch target height: $tag", bounds.bottom - bounds.top >= 48.dp)
        val semantics = button.fetchSemanticsNode()
        assertEquals(scale, semantics.layoutInfo.density.fontScale, 0f)
        assertEquals(semantics.size.width.toFloat(), semantics.boundsInRoot.width, 1f)
        assertEquals(semantics.size.height.toFloat(), semantics.boundsInRoot.height, 1f)
        val text = rule.onNode(hasText(label) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            .assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertTrue("Missing lines: $label", layout.lineCount > 0)
        assertEquals(label, layout.layoutInput.text.text)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized label: $label", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $label", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $label", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $label", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $label", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        val visible = text.fetchSemanticsNode().boundsInRoot
        assertEquals(layout.size.width.toFloat(), visible.width, 1f)
        assertEquals(layout.size.height.toFloat(), visible.height, 1f)
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText().trim() }

    private companion object {
        const val TIMEOUT = 25_000L
        const val HOST = "sede.example.es"
        const val OWNER = "Fixture certificate owner"
    }
}
