package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineSelection
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationContent
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationState
import dev.junta.firmamobile.ui.offlineverification.offlineVerificationStageRes
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave20OfflineVerifyFlowTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun stageMatrixAndLargeTextKeepResultsAndWarningsAvailable() {
        val empty = OfflineVerificationState()
        val selected = empty.copy(cmsSelected = true)
        val later = selected.copy(
            outcome = OfflineVerificationOutcome.INVALID,
            document = OfflineDocumentVerification(
                listOf(OfflineDocumentSignature("Fixture signer", null, true, true)),
                unsignedChanges = true,
            ),
            verifiedSigners = 1,
        )
        val matrix = buildList {
            add(empty to R.string.wave20_offline_choose_document)
            add(selected to R.string.wave20_offline_ready)
            OfflineInputKind.entries.forEach {
                add(selected.copy(picking = it) to R.string.wave20_offline_picking)
            }
            add(selected.copy(busy = true) to R.string.offline_verification_progress)
            OfflineVerificationOutcome.entries.forEach { outcome ->
                val label = if (outcome == OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED) {
                    R.string.wave20_offline_need_original
                } else R.string.wave20_offline_result_ready
                add(selected.copy(outcome = outcome, verifiedSigners = 1) to label)
                add(selected.copy(outcome = outcome, picking = OfflineInputKind.ORIGINAL) to R.string.wave20_offline_picking)
            }
            add(later to R.string.wave20_offline_result_ready)
        }
        val state = mutableStateOf(empty)
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { OfflineVerificationController(scope) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme { OfflineVerificationContent(state.value, controller, {}, {}) }
            }
        }
        for ((sample, label) in matrix) {
            assertEquals(label, offlineVerificationStageRes(sample))
            rule.runOnIdle { state.value = sample }
            val stage = node(if (sample.busy) "progress" else "stage")
            stage.performScrollTo().assertTextEquals(text(label))
            val layouts = mutableListOf<TextLayoutResult>()
            stage.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse(layouts.single().hasVisualOverflow)
            if (sample.busy) {
                stage.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                node("cancel").assertExists()
                node("pick-cms").assertIsNotEnabled()
            }
            if (sample.picking != null) {
                node("pick-cms").assertIsNotEnabled()
                node("pick-original").assertIsNotEnabled()
            }
            if (sample.outcome != null) {
                node("result").assertExists()
                node("verify").assertTextEquals(text(R.string.wave20_offline_verify_again))
                if (sample.canVerify) node("verify").assertIsEnabled() else node("verify").assertIsNotEnabled()
            }
        }
        rule.onNodeWithText(text(R.string.signature_verification_unsigned_changes)).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.wave17_signer_later_changes)).assertExists()
        rule.onNodeWithText(text(R.string.signature_verification_scope)).assertExists()
    }

    @Test
    fun detachedSelectionRepeatAndCloseRequireExplicitActions() = exerciseDetachedFlow(fontScale = 1f)

    @Test
    fun fullDialogAtLargeFontKeepsPickVerifyRepeatAndCloseReachable() = exerciseDetachedFlow(fontScale = 2.0f)

    @Test
    fun cmsPickerPreservesScrollUntilNewVerdictReturnsToTop() {
        RuntimeEnvironment.setFontScale(2f)
        lateinit var owner: OfflineVerificationController
        var selection: OfflineSelection? = null
        rule.setContent {
            val scope = rememberCoroutineScope()
            owner = remember {
                OfflineVerificationController(
                    scope, Dispatchers.Main.immediate,
                    verifyCms = { _, _ -> OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1) },
                )
            }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    OfflineVerificationDialog(
                        owner,
                        { selection = owner.beginSelection(OfflineInputKind.CMS) },
                        {},
                        {},
                    )
                }
            }
        }

        val scroll = rule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            useUnmergedTree = true,
        )
        fun axisRange() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun offset(): Float {
            val range = axisRange()
            return rule.runOnIdle { range.value() }
        }
        fun maxOffset(): Float {
            val range = axisRange()
            return rule.runOnIdle { range.maxValue() }
        }

        // Stay well inside the scroll range so a layout resize cannot explain a reset.
        assertEquals(0f, offset(), 0f)
        val distance = minOf(48f, maxOffset() / 2f)
        assertTrue("Dialog must have scrollable content", distance >= 1f)
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
        val beforePicking = offset()
        assertTrue("Initial viewport must be below the top", beforePicking > 0f)

        // Invoke the picker action without any implicit bring-into-view or manual scrolling.
        node("pick-cms").performSemanticsAction(SemanticsActions.OnClick) { it() }
        rule.runOnIdle {
            assertEquals(OfflineInputKind.CMS, owner.state.value.picking)
            assertFalse(owner.state.value.cmsSelected)
        }
        node("stage").assertTextEquals(text(R.string.wave20_offline_picking))
        node("pick-cms").assertIsNotEnabled()
        node("verify").assertIsNotEnabled()
        assertEquals(beforePicking, offset(), 0f)

        rule.runOnIdle {
            owner.completeSelection(checkNotNull(selection), object : OfflineDocumentSource {
                override fun declaredSize() = 2L
                override fun open() = OfflineOpenedDocument(declaredSize(), byteArrayOf(0x30, 0).inputStream())
            })
            assertEquals(null, owner.state.value.picking)
            assertTrue(owner.state.value.cmsSelected)
        }
        node("stage").assertTextEquals(text(R.string.wave20_offline_ready))
        node("result").assertDoesNotExist()
        val beforeVerify = offset()
        assertEquals(beforePicking, beforeVerify, 0f)
        assertTrue(beforeVerify > 0f)

        // The fixed footer does not scroll the dialog; only the new verdict should reset it.
        clickFooter("verify")
        rule.waitUntil(5_000) { owner.state.value.outcome != null }
        rule.runOnIdle { assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome) }
        node("result").assertExists()
        assertTrue("Result must still allow the previous offset", maxOffset() >= beforeVerify)
        assertEquals("New verdict must automatically return to the top", 0f, offset(), 0f)
    }

    private fun exerciseDetachedFlow(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        var calls = 0
        var terminals = 0
        var cmsPicks = 0
        var originalPicks = 0
        var closes = 0
        val visible = mutableStateOf(true)
        rule.setContent {
            val scope = rememberCoroutineScope()
            val owner = remember {
                OfflineVerificationController(scope, Dispatchers.Main.immediate, onTerminal = { terminals++ },
                    verifyCms = { _, original ->
                        calls++
                        if (original == null) OfflineCmsResult(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED)
                        else OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
                    })
            }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                JuntaFirmaTheme {
                    if (visible.value) OfflineVerificationDialog(
                        owner,
                        { cmsPicks++; owner.choose(OfflineInputKind.CMS) },
                        { originalPicks++; owner.choose(OfflineInputKind.ORIGINAL) },
                        { closes++; visible.value = false },
                    )
                }
            }
        }
        node("dialog").assertIsDisplayed()
        node("verify").assertIsDisplayed().assertIsNotEnabled()
        node("close").assertIsDisplayed()
        clickScrollable("pick-cms")
        node("stage").performScrollTo().assertIsDisplayed().assertTextEquals(text(R.string.wave20_offline_ready))
        node("pick-original").performScrollTo().assertIsDisplayed().assertIsEnabled()
        rule.runOnIdle { assertEquals(0, calls) }
        clickFooter("verify")
        node("stage").performScrollTo().assertIsDisplayed().assertTextEquals(text(R.string.wave20_offline_need_original))
        clickScrollable("pick-original")
        rule.runOnIdle { assertEquals(1, calls) }
        clickFooter("verify")
        node("stage").performScrollTo().assertIsDisplayed().assertTextEquals(text(R.string.wave20_offline_result_ready))
        node("verify").performScrollTo().assertIsDisplayed()
            .assertTextEquals(text(R.string.wave20_offline_verify_again))
        node("close").assertIsDisplayed()
        rule.runOnIdle { assertEquals(2, terminals) }
        clickScrollable("verify")
        node("result").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(3, terminals) }
        clickScrollable("pick-cms")
        node("result").assertDoesNotExist()
        clickFooter("close")
        node("dialog").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(3, calls)
            assertEquals(3, terminals)
            assertEquals(2, cmsPicks)
            assertEquals(1, originalPicks)
            assertEquals(1, closes)
        }
    }

    private fun OfflineVerificationController.choose(kind: OfflineInputKind) {
        completeSelection(checkNotNull(beginSelection(kind)), object : OfflineDocumentSource {
            override fun declaredSize() = 2L
            override fun open() = OfflineOpenedDocument(declaredSize(), byteArrayOf(0x30, 0).inputStream())
        })
    }

    private fun node(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")
    private fun clickScrollable(suffix: String) =
        node(suffix).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()

    // The AlertDialog footer is fixed, not a descendant of the scroll container.
    private fun clickFooter(suffix: String) =
        node(suffix).assertIsDisplayed().assertIsEnabled().performClick()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
}
