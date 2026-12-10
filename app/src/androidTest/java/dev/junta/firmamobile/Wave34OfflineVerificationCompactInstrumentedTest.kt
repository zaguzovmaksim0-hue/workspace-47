package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationState
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real 320dp short edge, system font scaling and app locales; no provider or crypto side effects. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave34OfflineVerificationCompactInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val localeManager get() = checkNotNull(context.getSystemService(LocaleManager::class.java))

    @Test
    fun compactActionsRemainReachableAcrossLocalesAndStates() {
        val originalLocales = localeManager.applicationLocales
        val originalFont = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalFont == "null" || originalFont.toFloatOrNull()?.isFinite() == true)
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            assertEquals("160", overrideValue("wm density", "Override density", Regex("[0-9]+")))
            assertEquals("320x720", overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            for (language in listOf("es", "en", "ca", "eu", "gl")) {
                setLocales(LocaleList.forLanguageTags(language))
                for (scale in listOf(1f, 2f)) {
                    shell("settings put system font_scale $scale")
                    assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        context.resources.configuration.fontScale == scale
                    }
                    for (landscape in listOf(false, true)) {
                        exercise(language, scale, landscape)
                    }
                }
            }
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            cleanupAll(
                primary,
                { setLocales(originalLocales) },
                {
                    shell(if (originalFont == "null") "settings delete system font_scale"
                        else "settings put system font_scale $originalFont")
                },
                { shell("wm size ${originalSize ?: "reset"}") },
                { shell("wm density ${originalDensity ?: "reset"}") },
                { assertEquals(originalLocales, localeManager.applicationLocales) },
                { assertEquals(originalFont, shell("settings get system font_scale").trim()) },
                { assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))) },
                { assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+"))) },
                {
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        context.resources.configuration.fontScale == originalScale
                    }
                },
            )
        }
    }

    // Run every restore and readback even if an earlier one fails.
    private fun cleanupAll(primary: Throwable?, vararg actions: () -> Unit) {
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

    private fun setLocales(locales: LocaleList) {
        instrumentation.runOnMainSync { localeManager.applicationLocales = locales }
        rule.waitUntil(timeoutMillis = TIMEOUT) { localeManager.applicationLocales == locales }
        assertEquals(locales, localeManager.applicationLocales)
    }

    private fun exercise(language: String, scale: Float, landscape: Boolean) {
        val visible = mutableStateOf(true)
        var dismissals = 0
        var terminalCalls = 0
        lateinit var owner: OfflineVerificationController
        lateinit var labels: Map<Int, String>
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            configure(scenario, language, scale, landscape)
            scenario.onActivity { activity ->
                labels = listOf(
                    R.string.signature_verification_title,
                    R.string.offline_verification_verify,
                    R.string.offline_verification_close,
                    R.string.wave20_offline_verify_again,
                    R.string.wave11_verdict_choose_original,
                    R.string.signature_verification_pick,
                    R.string.wave20_offline_choose_document,
                    R.string.wave20_offline_ready,
                    R.string.wave20_offline_need_original,
                    R.string.wave20_offline_result_ready,
                ).associateWith { activity.getString(it) }
                owner = OfflineVerificationController(
                    activity.lifecycleScope,
                    Dispatchers.Main.immediate,
                    onTerminal = { terminalCalls++ },
                    verifyCms = { _, original ->
                        if (original == null) OfflineCmsResult(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED)
                        else OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
                    },
                )
                activity.setContent {
                    JuntaFirmaTheme {
                        if (visible.value) OfflineVerificationDialog(
                            owner,
                            { owner.choose(OfflineInputKind.CMS) },
                            { owner.choose(OfflineInputKind.ORIGINAL) },
                            { dismissals++; visible.value = false },
                        )
                    }
                }
            }

            rule.onAllNodesWithTag(tag("dialog")).assertCountEquals(1)
            val title = node("title", unmerged = true).assertIsDisplayed()
            title.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            assertFullText(title, labels.getValue(R.string.signature_verification_title))

            assertStage(labels.getValue(R.string.wave20_offline_choose_document))
            assertFooter(labels, verifyEnabled = false)
            rule.runOnIdle { assertEquals(0, terminalCalls) }

            node("pick-cms").performScrollTo()
            assertAction("pick-cms", labels.getValue(R.string.signature_verification_pick))
                .assertIsEnabled().performTouchInput { click() }
            assertStage(labels.getValue(R.string.wave20_offline_ready))
            assertFooter(labels, verifyEnabled = true)
            rule.runOnIdle { assertEquals(0, terminalCalls) }
            node("verify").performTouchInput { click() }

            awaitOutcome(owner, OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED)
            assertStage(labels.getValue(R.string.wave20_offline_need_original))
            assertResultActions(labels)
            node("pick-original").performScrollTo()
            assertAction("pick-original", labels.getValue(R.string.wave11_verdict_choose_original))
                .assertIsEnabled().performTouchInput { click() }

            assertStage(labels.getValue(R.string.wave20_offline_ready))
            assertFooter(labels, verifyEnabled = true)
            rule.runOnIdle { assertEquals(1, terminalCalls) }
            node("verify").performTouchInput { click() }

            awaitOutcome(owner, OfflineVerificationOutcome.VERIFIED)
            assertStage(labels.getValue(R.string.wave20_offline_result_ready))
            assertResultActions(labels)
            node("close").performTouchInput { click() }
            node("dialog").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(2, terminalCalls)
                assertEquals(1, dismissals)
                assertEquals(OfflineVerificationState(), owner.state.value)
            }
        }
    }

    private fun configure(
        scenario: ActivityScenario<ComponentActivity>,
        language: String,
        scale: Float,
        landscape: Boolean,
    ) {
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
                    config.locales[0].language == language && config.densityDpi == 160 &&
                    (if (landscape) config.screenHeightDp <= 320 && config.screenWidthDp > 360
                    else config.screenWidthDp == 320)
            }
            ready
        }
        assertEquals(LocaleList.forLanguageTags(language), localeManager.applicationLocales)
        assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
    }

    private fun assertStage(label: String) {
        node("stage").performScrollTo().assertIsDisplayed().assertTextEquals(label)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    private fun assertFooter(labels: Map<Int, String>, verifyEnabled: Boolean) {
        val verify = assertAction("verify", labels.getValue(R.string.offline_verification_verify))
        val close = assertAction("close", labels.getValue(R.string.offline_verification_close)).assertIsEnabled()
        if (verifyEnabled) verify.assertIsEnabled() else verify.assertIsNotEnabled()
        val upper = verify.getUnclippedBoundsInRoot()
        val lower = close.getUnclippedBoundsInRoot()
        assertTrue("Verify and Close must be stacked", upper.bottom <= lower.top)
        assertEquals(upper.left, lower.left)
        assertEquals(upper.right, lower.right)
        assertFooterWidth(close)
    }

    private fun assertResultActions(labels: Map<Int, String>) {
        val close = assertAction("close", labels.getValue(R.string.offline_verification_close)).assertIsEnabled()
        assertFooterWidth(close)
        // The existing retry belongs to the single scrolling body, not to the footer.
        node("verify").performScrollTo()
        assertAction("verify", labels.getValue(R.string.wave20_offline_verify_again)).assertIsEnabled()
        close.assertIsDisplayed()
        assertFullBounds(close)
    }

    private fun assertFooterWidth(action: SemanticsNodeInteraction) {
        val dialog = node("dialog").getUnclippedBoundsInRoot()
        val bounds = action.getUnclippedBoundsInRoot()
        assertEquals(dialog.left + 12.dp, bounds.left)
        assertEquals(dialog.right - 12.dp, bounds.right)
    }

    private fun assertAction(suffix: String, label: String): SemanticsNodeInteraction {
        rule.onAllNodesWithTag(tag(suffix), useUnmergedTree = true).assertCountEquals(1)
        val action = node(suffix).assertIsDisplayed().assertHasClickAction()
        assertFullBounds(action)
        val bounds = action.getUnclippedBoundsInRoot()
        assertTrue("Narrow target: $suffix", bounds.width >= 48.dp)
        assertTrue("Short target: $suffix", bounds.height >= 48.dp)
        val text = rule.onNode(hasText(label) and hasAnyAncestor(hasTestTag(tag(suffix))), useUnmergedTree = true)
        assertFullText(text, label)
        return action
    }

    private fun assertFullText(node: SemanticsNodeInteraction, label: String) {
        node.assertIsDisplayed().assertTextEquals(label)
        assertFullBounds(node)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertEquals(1, layouts.size)
        val layout = layouts.single()
        assertTrue("Missing lines: $label", layout.lineCount > 0)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $label", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $label", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $label", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $label", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $label", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
    }

    private fun assertFullBounds(node: SemanticsNodeInteraction) {
        val bounds = node.getUnclippedBoundsInRoot()
        val clipped = node.fetchSemanticsNode().boundsInRoot
        val density = rule.density
        assertTrue(clipped.width > 0f && clipped.height > 0f)
        assertEquals(density.run { bounds.width.toPx() }, clipped.width, 1f)
        assertEquals(density.run { bounds.height.toPx() }, clipped.height, 1f)
    }

    private fun awaitOutcome(owner: OfflineVerificationController, outcome: OfflineVerificationOutcome) {
        rule.waitUntil(timeoutMillis = TIMEOUT) { owner.state.value.outcome == outcome }
        rule.waitForIdle()
    }

    private fun OfflineVerificationController.choose(kind: OfflineInputKind) {
        completeSelection(checkNotNull(beginSelection(kind)), object : OfflineDocumentSource {
            override fun declaredSize() = 2L
            override fun open() = OfflineOpenedDocument(declaredSize(), byteArrayOf(0x30, 0).inputStream())
        })
    }

    private fun node(suffix: String, unmerged: Boolean = false) =
        rule.onNodeWithTag(tag(suffix), useUnmergedTree = unmerged)

    private fun tag(suffix: String) = "offline-verification-$suffix"

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        if (value != null) check(pattern.matches(value))
        return value
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    companion object {
        private const val TIMEOUT = 25_000L
    }
}
