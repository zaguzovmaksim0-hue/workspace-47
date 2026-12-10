package dev.junta.firmamobile

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.download.DocumentDownloadPlan
import dev.junta.firmamobile.browser.download.DocumentDownloadProblem
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DownloadPresentation
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave21ReceiptDownloadAccessibilityTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun portraitActionsStayVisibleAtDoubleFont() = checkViewport(false)

    @Test fun compactLandscapeActionsAndRecoveryRemainReachable() = checkViewport(true)

    private fun checkViewport(compact: Boolean) {
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://portal.other.example/page", "https://download.synthetic.example/receipt",
            "Receipt.pdf", "application/pdf", 1024, "Synthetic", null,
        ))
        val name = "Justificante de presentación electrónica ".repeat(12) + ".pdf"
        val state = mutableStateOf(DownloadPresentation(DocumentDownloadState.READY, 1024, fileName = name))
        var saves = 0
        var closes = 0
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                val orientation = if (compact) Configuration.ORIENTATION_LANDSCAPE
                    else Configuration.ORIENTATION_PORTRAIT
                scenario.onActivity { activity ->
                    if (activity.resources.configuration.orientation != orientation) {
                        activity.requestedOrientation = if (compact) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                }
                rule.waitUntil(timeoutMillis = 5_000) {
                    var ready = false
                    scenario.onActivity { ready = it.resources.configuration.orientation == orientation }
                    ready
                }
                lateinit var label: (Int) -> String
                lateinit var formatted: String
                scenario.onActivity { activity ->
                    label = { activity.getString(it) }
                    formatted = activity.getString(R.string.wave21_download_prepared_size,
                        Formatter.formatShortFileSize(activity, 1024))
                    activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                            MaterialTheme {
                                Box(if (compact) Modifier.size(560.dp, 240.dp) else Modifier.size(320.dp, 560.dp)) {
                                    DocumentDownloadScreen(plan, state.value, onStart = { error("No replay") },
                                        onSave = { saves++ }, onClose = { closes++ })
                                }
                            }
                        }
                    }
                }
                val save = rule.onNodeWithTag("download-save")
                val close = rule.onNodeWithTag("download-close")
                val status = rule.onNodeWithTag("download-status")
                val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
                if (compact) save.performScrollTo()
                save.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
                if (compact) close.performScrollTo()
                close.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                status.performScrollTo().assert(polite).assertIsDisplayed()
                rule.onNodeWithTag("download-file-name").assertTextEquals(name)
                rule.onNodeWithTag("download-source").assertDoesNotExist()
                rule.onNodeWithTag("download-size").performScrollTo().assertTextEquals(formatted)
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                rule.onNodeWithText(label(R.string.document_download_foreign)).performScrollTo().assertIsDisplayed()
                rule.runOnIdle { state.value = DownloadPresentation(DocumentDownloadState.COPYING, 1024) }
                status.performScrollTo().assertTextEquals(label(R.string.document_download_copying))
                rule.onNodeWithTag("download-size").assertDoesNotExist()
                save.assertDoesNotExist()
                close.performScrollTo().assertIsDisplayed()
                rule.runOnIdle {
                    state.value = DownloadPresentation(
                        DocumentDownloadState.FAILED, 1024, DocumentDownloadProblem.NETWORK,
                    )
                }
                status.performScrollTo().assert(polite).assertTextEquals(label(R.string.wave17_download_network))
                rule.onNodeWithTag("download-recovery-hint").performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(label(R.string.wave17_download_no_replay)).performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("download-start").assertDoesNotExist()
                save.assertDoesNotExist()
                close.performScrollTo().assertTextEquals(label(R.string.wave17_download_return_portal)).performClick()
                rule.runOnIdle { assertEquals(1, saves); assertEquals(1, closes) }
            }
        } finally {
            plan.discard()
        }
    }

    @Test fun sourceDisclosureRetainsAccessibleStateAtRealFontScales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = shell("settings get system font_scale")
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                rule.waitUntil(timeoutMillis = 25_000L) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseDisclosure(scale)
            }
        } finally {
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale"))
            rule.waitUntil(timeoutMillis = 25_000L) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseDisclosure(scale: Float) {
        val plan = checkNotNull(DocumentDownloadPlan.create(
            "https://portal.other.example/page", "https://download.synthetic.example/receipt?fixture=private",
            "Receipt.pdf", "application/pdf", 1024, "Synthetic", null,
        ))
        val state = mutableStateOf(DownloadPresentation(DocumentDownloadState.READY, 1024))
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                rule.waitUntil(timeoutMillis = 25_000L) {
                    var ready = false
                    scenario.onActivity {
                        ready = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
                            it.resources.configuration.fontScale == scale
                    }
                    ready
                }
                lateinit var labels: DisclosureLabels
                scenario.onActivity { activity ->
                    assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                    labels = DisclosureLabels(
                        activity.getString(R.string.native_consent_expanded),
                        activity.getString(R.string.native_consent_collapsed),
                        activity.getString(R.string.document_download_server, "https://download.synthetic.example"),
                    )
                    activity.setContent {
                        MaterialTheme {
                            Box(Modifier.size(320.dp, 560.dp).testTag("receipt-viewport")) {
                                DocumentDownloadScreen(plan, state.value, onStart = { error("No replay") },
                                    onSave = {}, onClose = {})
                            }
                        }
                    }
                }
                rule.onNodeWithTag("receipt-viewport").assertWidthIsEqualTo(320.dp)
                exerciseTransitions(state, labels)
            }
        } finally {
            plan.discard()
        }
    }

    private fun exerciseTransitions(
        state: MutableState<DownloadPresentation>,
        labels: DisclosureLabels,
    ) {
        assertDisclosure(false, labels)
        assertActionsReachable()
        toggleDisclosure()
        assertDisclosure(true, labels)
        assertActionsReachable()

        for (next in listOf(DocumentDownloadState.PICKING, DocumentDownloadState.READY,
            DocumentDownloadState.SAVE_FAILED)) {
            changeState(state, next)
            assertDisclosure(true, labels)
            assertActionsReachable(next)
        }
        toggleDisclosure()
        assertDisclosure(false, labels)
        assertActionsReachable(DocumentDownloadState.SAVE_FAILED)
        exerciseSeededTransitions(state, labels)
    }

    private fun exerciseSeededTransitions(
        state: MutableState<DownloadPresentation>,
        labels: DisclosureLabels,
    ) {
        val random = Random(3005)
        var expanded = false
        // Exercise synthetic picker cancellation / save failure presentations with reproducible toggles.
        repeat(3) {
            for (next in listOf(DocumentDownloadState.PICKING, DocumentDownloadState.READY,
                DocumentDownloadState.SAVE_FAILED)) {
                changeState(state, next)
                assertDisclosure(expanded, labels)
                if (random.nextBoolean()) {
                    toggleDisclosure()
                    expanded = !expanded
                    assertDisclosure(expanded, labels)
                }
                assertActionsReachable(next)
            }
        }
    }

    private fun changeState(
        state: MutableState<DownloadPresentation>,
        next: DocumentDownloadState,
    ) {
        rule.runOnIdle {
            state.value = DownloadPresentation(next, 1024,
                if (next == DocumentDownloadState.SAVE_FAILED) DocumentDownloadProblem.STORAGE else null)
        }
    }

    private fun toggleDisclosure() {
        rule.onNodeWithTag("download-source-toggle").performScrollTo().performClick()
    }

    private fun assertDisclosure(expanded: Boolean, labels: DisclosureLabels) {
        val expected = if (expanded) labels.expanded else labels.collapsed
        rule.onNodeWithTag("download-source-toggle").performScrollTo().assertIsDisplayed()
            .assertHasClickAction().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expected))
        val source = rule.onNodeWithTag("download-source")
        if (expanded) source.performScrollTo().assertIsDisplayed().assertTextEquals(labels.source)
        else source.assertDoesNotExist()
    }

    private fun assertActionsReachable(state: DocumentDownloadState = DocumentDownloadState.READY) {
        val save = rule.onNodeWithTag("download-save")
        val close = rule.onNodeWithTag("download-close")
        if (state == DocumentDownloadState.PICKING) {
            save.assertDoesNotExist()
            close.assertDoesNotExist()
        } else {
            save.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .assertIsEnabled().assertHasClickAction()
            close.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .assertIsEnabled().assertHasClickAction()
        }
    }

    private data class DisclosureLabels(val expanded: String, val collapsed: String, val source: String)

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }
}
