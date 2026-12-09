package dev.junta.firmamobile.ui.offlineverification

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import kotlin.random.Random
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
@Config(sdk = [35], qualifiers = "es-w360dp-h800dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave17SignerRowStatusTest {
    @get:Rule val rule = createComposeRule()

    private val combinations = listOf(false, true).flatMap { verified ->
        listOf(false, true).map { later -> verified to later }
    }

    @Test
    fun collapsedRowsExposeAllFourCombinationsAndSeededLists() {
        val random = Random(1704)
        val samples = listOf(combinations) + List(12) {
            List(random.nextInt(2, 9)) { random.nextBoolean() to random.nextBoolean() }
        }
        val state = mutableStateOf(result(signers(samples.first())))
        mount(state)
        for (sample in samples) {
            val rows = signers(sample)
            rule.runOnIdle { state.value = result(rows) }
            rows.forEachIndexed { index, signer ->
                assertCollapsed(index + 1, signer)
                rule.onNodeWithText(checkNotNull(signer.claimedTime), substring = true).assertDoesNotExist()
            }
            rule.onNodeWithText(text(R.string.signature_verification_scope)).assertExists()
            rule.onNodeWithText(text(R.string.signature_verification_unsigned_changes)).assertExists()
        }
    }

    @Test
    fun disclosureSemanticsAndReplacementResetEvenWhenFirstSignerMatches() {
        val rows = signers(combinations)
        val state = mutableStateOf(result(rows))
        mount(state)
        val first = row(1).assertHasClickAction().assert(stateDescription(R.string.wave17_signer_collapsed))
        first.performScrollTo().performClick()
        first.assert(stateDescription(R.string.wave17_signer_expanded))
        row(2).assert(stateDescription(R.string.wave17_signer_collapsed))
        rule.onNodeWithText("fixture-time-1", substring = true).assertExists()
        rule.onNodeWithText("fixture-time-2", substring = true).assertDoesNotExist()
        first.performScrollTo().performClick()
        assertCollapsed(1, rows.first())
        first.performScrollTo().performClick()
        val replacement = listOf(rows.first(), rows[1].copy(signer = "Replacement signer"))
        rule.runOnIdle { state.value = result(replacement) }
        assertCollapsed(1, rows.first())
        rule.onNodeWithText("fixture-time-1", substring = true).assertDoesNotExist()
        first.performScrollTo().performClick()
        // The controller clears the previous result before publishing the next document.
        rule.runOnIdle { state.value = OfflineVerificationState() }
        first.assertDoesNotExist()
        rule.runOnIdle { state.value = result(replacement) }
        assertCollapsed(1, rows.first())
    }

    @Test
    fun longSpanishNameAndStatusReflowWithoutClippingAt200Percent() {
        val name = "María de los Ángeles Fernández de la Torre y Rodríguez de la Vega"
        val signer = OfflineDocumentSignature(name, "fixture-time-1", false, true)
        mount(mutableStateOf(result(listOf(signer))), scale = 2f)
        val labels = expectedLabels(1, signer)
        row(1).performScrollTo().assertHeightIsAtLeast(48.dp)
        for (label in labels) {
            val layouts = mutableListOf<TextLayoutResult>()
            val action = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!
            rule.runOnIdle { assertTrue(action(layouts)) }
            val layout = layouts.single()
            assertFalse(label, layout.hasVisualOverflow)
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
            if (label == labels.first()) assertTrue(layout.lineCount > 1)
        }
    }

    private fun mount(state: androidx.compose.runtime.State<OfflineVerificationState>, scale: Float = 1f) {
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { OfflineVerificationController(scope) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                JuntaFirmaTheme {
                    Box(Modifier.width(320.dp)) {
                        OfflineVerificationContent(state.value, controller, {}, {})
                    }
                }
            }
        }
    }

    private fun result(rows: List<OfflineDocumentSignature>) = OfflineVerificationState(
        outcome = OfflineVerificationOutcome.INVALID,
        document = OfflineDocumentVerification(rows, unsignedChanges = true),
        verifiedSigners = rows.count { it.verified },
    )

    private fun signers(flags: List<Pair<Boolean, Boolean>>) = flags.mapIndexed { index, (verified, later) ->
        OfflineDocumentSignature("Signer ${index + 1}", "fixture-time-${index + 1}", verified, later)
    }

    private fun row(number: Int) = rule.onNodeWithTag("offline-verification-signer-$number")

    private fun expectedLabels(number: Int, signer: OfflineDocumentSignature): List<String> = buildList {
        add(RuntimeEnvironment.getApplication().getString(R.string.signature_verification_signer, number, signer.signer))
        add(text(if (signer.verified) R.string.wave17_signer_local_checked else R.string.wave17_signer_local_not_verified))
        if (signer.laterChanges) add(text(R.string.wave17_signer_later_changes))
    }

    private fun assertCollapsed(number: Int, signer: OfflineDocumentSignature) {
        row(number).assert(stateDescription(R.string.wave17_signer_collapsed))
            .assertTextEquals(*expectedLabels(number, signer).toTypedArray())
    }

    private fun stateDescription(id: Int) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(id))

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
}
