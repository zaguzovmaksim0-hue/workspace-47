package dev.junta.firmamobile

import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import dev.junta.firmamobile.ui.savedCertificateKeyDeletionDialog
import dev.junta.firmamobile.ui.savedCertificatesSection
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20CertificateRemovalInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun bothEntryTypesRequireNamedConfirmationAtDoubleFontScale() {
        val file = StoredCertificateEntry(
            "file", 1, StoredCertificateReference(
                Uri.parse("content://fixture/file"), "Alfa.p12", "application/x-pkcs12", 100, null,
            ),
        )
        val key = StoredCertificateEntry(
            "key", 1, null, StoredSigningKeyReference(
                1, "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
                StoredKeystoreLevel.TEE, "b".repeat(64), "Beta.pfx",
            ),
        )
        val entries = mutableStateOf(listOf(file, key))
        val removed = mutableListOf<String>()
        withWave14Content({
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(entries.value),
                onAdd = {}, onSwitch = {},
                onRemove = { entry ->
                    removed += entry.id
                    entries.value = entries.value.filterNot { it.id == entry.id }
                },
            )
            CompositionLocalProvider(
                LocalSavedCertificates provides actions,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    savedCertificatesSection(CertificateUiState.NoCertificate())
                }
            }
        }) { activity ->
            val expected = mutableListOf<String>()
            for (entry in listOf(file, key)) {
                val name = entry.signingKey?.displayName ?: requireNotNull(entry.reference).displayName
                val warning = activity.getString(if (entry.signingKey == null)
                    R.string.wave20_cert_removal_record_warning else R.string.wave20_cert_removal_key_warning)
                fun open() {
                    rule.onNodeWithContentDescription(activity.getString(R.string.saved_certificate_remove_named, name))
                        .performScrollTo().performClick()
                    rule.onNodeWithTag("certificate-removal-name").performScrollTo().assertTextEquals(name)
                    rule.onNodeWithTag("certificate-removal-warning").performScrollTo().assertTextEquals(warning)
                    rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed().assertIsEnabled()
                    rule.onNodeWithTag("cancel-key-deletion").assertIsDisplayed().assertIsEnabled()
                    rule.runOnIdle { assertEquals(expected, removed) }
                }
                open()
                rule.onNodeWithTag("cancel-key-deletion").performClick()
                rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
                rule.onNodeWithTag("saved-certificate-${entry.id}").assertExists()
                rule.runOnIdle { assertEquals(expected, removed) }
                open()
                rule.onNodeWithTag("confirm-key-deletion").performClick()
                expected += entry.id
                rule.onNodeWithTag("saved-certificate-${entry.id}").assertDoesNotExist()
                rule.runOnIdle { assertEquals(expected, removed) }
            }
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun compactRemovalMatrixUsesRealFontScaleAndSafeTerminalActions() {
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
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    val config = instrumentation.targetContext.resources.configuration
                    config.fontScale == scale && config.screenWidthDp == 320
                }
                for (language in listOf("es", "en", "ca", "eu", "gl")) {
                    for (withKey in listOf(false, true)) {
                        exerciseCompactDialog(language, withKey, scale)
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
            assertEquals(originalScale, shell("settings get system font_scale").trim())
            assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalConfigurationScale
            }
        }
    }

    private fun exerciseCompactDialog(language: String, withKey: Boolean, scale: Float) {
        val visible = mutableStateOf(true)
        var confirmed = 0
        var dismissed = 0
        val name = "Certificate of representation for a very long organisation name ".repeat(3).trim() + ".p12"
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var delete: String
            lateinit var cancel: String
            lateinit var warning: String
            scenario.onActivity { activity ->
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                val config = Configuration(activity.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(language))
                }
                val localized = activity.createConfigurationContext(config)
                delete = localized.getString(R.string.wave14_cert_delete_action)
                cancel = localized.getString(R.string.cancel)
                warning = localized.getString(if (withKey) R.string.wave20_cert_removal_key_warning
                    else R.string.wave20_cert_removal_record_warning)
                activity.setContent {
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalContext provides localized,
                        LocalResources provides localized.resources,
                    ) {
                        MaterialTheme {
                            if (visible.value) {
                                savedCertificateKeyDeletionDialog(
                                    onConfirm = { confirmed++ },
                                    onDismiss = { dismissed++; visible.value = false },
                                    certificateName = name,
                                    withKey = withKey,
                                )
                            }
                        }
                    }
                }
            }
            val confirmButton = rule.onNodeWithTag(CONFIRM).assertIsEnabled()
            val cancelButton = rule.onNodeWithTag(CANCEL).assertIsEnabled()
            awaitStableDialogGeometry(scenario)
            assertStackedActions(delete, cancel)
            assertScrollableWarning(name, warning)
            awaitStableDialogGeometry(scenario)
            assertStackedActions(delete, cancel)
            rule.runOnIdle { assertEquals(0, confirmed) }

            cancelButton.performClick()
            confirmButton.assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0, confirmed)
                assertEquals(1, dismissed)
                visible.value = true
            }
            confirmButton.assertIsDisplayed()
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                var focused = false
                scenario.onActivity { focused = focusedDialogGeometry(it) != null }
                focused
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            awaitDialogDismissed(scenario) { dismissed == 2 }
            rule.waitForIdle()
            confirmButton.assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0, confirmed)
                assertEquals(2, dismissed)
                visible.value = true
            }
            confirmButton.assertIsDisplayed()
            tapOutsideDialog(scenario)
            awaitDialogDismissed(scenario) { dismissed == 3 }
            rule.waitForIdle()
            confirmButton.assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0, confirmed)
                assertEquals(3, dismissed)
                visible.value = true
            }

            // Invoke the same semantics callback twice before recomposition can disable it.
            confirmButton.assertIsEnabled()
            val action = checkNotNull(confirmButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            rule.runOnIdle {
                action()
                action()
                assertEquals(1, confirmed)
                assertEquals(3, dismissed)
            }
            confirmButton.assertIsNotEnabled()
            cancelButton.assertIsNotEnabled()
        }
    }

    private fun awaitDialogDismissed(scenario: ActivityScenario<ComponentActivity>, isDismissed: () -> Boolean) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var ready = false
            scenario.onActivity { activity ->
                ready = isDismissed() && activity.window.decorView.hasWindowFocus()
            }
            ready
        }
    }

    private fun awaitStableDialogGeometry(scenario: ActivityScenario<ComponentActivity>): Pair<Rect, Rect> {
        rule.waitForIdle()
        var settled: Pair<Rect, Rect>? = null
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var snapshot: Pair<Rect, Rect>? = null
            scenario.onActivity { snapshot = focusedDialogGeometry(it) }
            // Require two consecutive identical, laid-out and focused window snapshots.
            val stable = snapshot != null && snapshot == settled
            settled = snapshot
            stable
        }
        return checkNotNull(settled)
    }

    private fun tapOutsideDialog(scenario: ActivityScenario<ComponentActivity>) {
        val (dialog, safe) = awaitStableDialogGeometry(scenario)
        val margins = listOf(
            Rect(safe.left, safe.top, safe.right, minOf(safe.bottom, dialog.top)),
            Rect(safe.left, maxOf(safe.top, dialog.bottom), safe.right, safe.bottom),
            Rect(safe.left, safe.top, minOf(safe.right, dialog.left), safe.bottom),
            Rect(maxOf(safe.left, dialog.right), safe.top, safe.right, safe.bottom),
        )
        val margin = margins.filterNot { it.isEmpty }.maxByOrNull { it.width() * it.height() }
        if (margin == null) {
            // The compact dialog may cover every safe pixel. Back is the only safe
            // terminal gesture in this case; never tap through a destructive action.
            assertTrue("Expected the dialog to cover the safe area", dialog.contains(safe))
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            return
        }
        val x = margin.centerX()
        val y = margin.centerY()
        assertTrue("Tap ($x, $y) must be inside safe screen bounds $safe", safe.contains(x, y))
        assertTrue("Tap ($x, $y) must be strictly outside dialog $dialog",
            !dialog.contains(x, y))
        shell("input tap $x $y")
    }

    private fun focusedDialogGeometry(activity: ComponentActivity): Pair<Rect, Rect>? {
        // WindowInspector exposes actual process window roots, including the separate dialog decor.
        val root = WindowInspector.getGlobalWindowViews().singleOrNull {
            it !== activity.window.decorView && it.hasWindowFocus() && it.isShown
        } ?: return null
        if (!root.isLaidOut || root.isLayoutRequested || root.width <= 0 || root.height <= 0) return null
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val (left, top) = location
        val dialog = Rect(left, top, left + root.width, top + root.height)

        val metrics = activity.windowManager.currentWindowMetrics
        val safe = Rect(metrics.bounds)
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                WindowInsets.Type.systemGestures() or WindowInsets.Type.tappableElement(),
        )
        safe.set(safe.left + insets.left, safe.top + insets.top,
            safe.right - insets.right, safe.bottom - insets.bottom)
        safe.inset(1, 1)
        return if (safe.isEmpty) null else dialog to safe
    }

    private fun assertStackedActions(delete: String, cancel: String) {
        assertFalse(delete == cancel)
        val confirm = rule.onNodeWithTag(CONFIRM).assertTextEquals(delete)
        val dismiss = rule.onNodeWithTag(CANCEL).assertTextEquals(cancel)
        assertFullBounds(confirm)
        assertFullBounds(dismiss)
        val upper = confirm.getUnclippedBoundsInRoot()
        val lower = dismiss.getUnclippedBoundsInRoot()
        assertEquals(upper.left, lower.left)
        assertEquals(upper.right, lower.right)
        assertTrue(upper.width >= 200.dp)
        assertTrue(upper.height >= 48.dp && lower.height >= 48.dp)
        assertTrue("Expected confirm ($upper) above cancel ($lower)", upper.bottom <= lower.top)
        for ((label, button) in listOf(delete to confirm, cancel to dismiss)) {
            val text = rule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            assertFullBounds(text)
            assertTextLayout(text)
            val outer = button.fetchSemanticsNode().boundsInRoot
            val inner = text.fetchSemanticsNode().boundsInRoot
            assertTrue(inner.left >= outer.left && inner.right <= outer.right)
            assertTrue(inner.top >= outer.top && inner.bottom <= outer.bottom)
        }
    }

    private fun assertScrollableWarning(name: String, warning: String) {
        val nameNode = rule.onNodeWithTag("certificate-removal-name", useUnmergedTree = true)
        val warningNode = rule.onNodeWithTag("certificate-removal-warning", useUnmergedTree = true)
        nameNode.performScrollTo().assertIsDisplayed().assertTextEquals(name)
        assertTextLayout(nameNode)
        warningNode.performScrollTo().assertIsDisplayed().assertTextEquals(warning)
        assertTextLayout(warningNode)
        val scroll = rule.onNode(
            hasScrollAction() and hasAnyDescendant(hasTestTag("certificate-removal-warning")),
            useUnmergedTree = true,
        )
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        warningNode.assertIsDisplayed()
        val bottom = warningNode.getUnclippedBoundsInRoot().bottom
        val clipped = warningNode.fetchSemanticsNode().boundsInRoot.bottom
        assertEquals(rule.density.run { bottom.toPx() }, clipped, 2f)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -10_000f) }
        nameNode.assertIsDisplayed()
    }

    private fun assertTextLayout(node: SemanticsNodeInteraction) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.isNotEmpty())
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        for (layout in layouts) {
            val text = layout.layoutInput.text
            assertTrue("Missing lines: $text", layout.lineCount > 0)
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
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
        node.assertIsDisplayed()
        val unclipped = node.getUnclippedBoundsInRoot()
        val clipped = node.fetchSemanticsNode().boundsInRoot
        assertEquals(rule.density.run { unclipped.width.toPx() }, clipped.width, 1f)
        assertEquals(rule.density.run { unclipped.height.toPx() }, clipped.height, 1f)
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
        const val CONFIRM = "confirm-key-deletion"
        const val CANCEL = "cancel-key-deletion"
    }
}
