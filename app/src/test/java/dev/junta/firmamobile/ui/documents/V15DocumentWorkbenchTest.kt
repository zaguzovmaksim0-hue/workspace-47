package dev.junta.firmamobile.ui.documents

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.assertAllTextLayoutsReadable
import dev.junta.firmamobile.ui.certtools.CertificateHealthEntry
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.juntaFirmaTheme
import org.junit.Assert.assertEquals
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
@Config(qualifiers = "es-rES-w412dp-h915dp-port-mdpi", sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class V15DocumentWorkbenchTest {
    @get:Rule val rule = createComposeRule()
    private val width = mutableStateOf(412)
    private val scale = mutableStateOf(1f)
    private val unlocked = mutableStateOf(false)

    @Test
    fun fullWidthSigningPrecedesAdaptiveVerificationAndHistoryWithoutOverlappingCertificate() {
        render()
        for (size in listOf(412, 360, 320)) {
            for (font in listOf(1f, 1.4f, 2f)) {
                rule.runOnIdle { width.value = size; scale.value = font }
                val sign = bounds("open-document-sign")
                val verify = bounds("open-offline-verification")
                val history = bounds("open-verification-journal")
                assertTrue(verify.top >= sign.bottom + 12.dp)
                assertEquals(sign.left, verify.left)
                assertEquals(sign.right, history.right)
                if (size >= 360 && font == 1f) {
                    assertEquals(verify.top, history.top)
                    assertEquals(verify.bottom, history.bottom)
                    assertTrue(history.left >= verify.right + 12.dp)
                } else {
                    assertTrue(history.top >= verify.bottom + 12.dp)
                    assertEquals(verify.left, history.left)
                    assertEquals(verify.right, history.right)
                }
                assertTrue(bounds("v15-health-card").top >= history.bottom + 12.dp)
                assertTrue(bounds("dv-shelf-0").top >= bounds("v15-health-card").bottom + 12.dp)
                assertTrue(bounds("dv-shelf-1").top >= bounds("dv-shelf-0").bottom)
            }
        }
    }

    @Test
    fun historyDoesNotUnlockAndSignHintFollowsTheActiveSession() {
        render()
        val sign = rule.onNodeWithTag("open-document-sign")
        sign.assertTextContains(label(R.string.dv_unlock_hint))
        rule.onNodeWithTag("open-verification-journal").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("verification-journal-dialog").assertIsDisplayed()
        rule.onNodeWithTag("verification-journal-close").performClick()
        rule.runOnIdle { unlocked.value = true }
        sign.assertTextContains(label(R.string.dv_sign_hint))
        rule.onNodeWithTag("v15-health-card").performScrollTo().performClick()
        rule.onNodeWithTag("v15-health-details").assertIsDisplayed()
    }

    @Test
    fun lockedDeskExplainsAccessAndKeepsOfflineVerificationIndependent() {
        render()
        val sign = rule.onNodeWithTag("open-document-sign")
        sign.assertHasClickAction().assertTextContains(label(R.string.cobre_documents_home))
        rule.onAllNodes(
            hasAnyAncestor(hasTestTag("open-document-sign")) and hasClickAction(), useUnmergedTree = true,
        ).assertCountEquals(0)
        rule.onNodeWithTag("open-offline-verification").assert(state(R.string.dv_verify_hint))
            .assertTextContains(label(R.string.cobre_documents_offline)).performClick()
        rule.onNodeWithTag("offline-verification-dialog").assertIsDisplayed()
        rule.onNodeWithTag("offline-verification-close").performClick()
        rule.runOnIdle { unlocked.value = true }
        sign.assertTextContains(label(R.string.dv_pick_pdf))
        rule.runOnIdle { unlocked.value = false }
        sign.assertTextContains(label(R.string.cobre_documents_home))
    }

    @Test
    @Config(qualifiers = "eu-rES-w320dp-h640dp-port-mdpi")
    fun expandedToolsAreReadableWithLargeTypeAndDescribeTheirState() {
        width.value = 320
        scale.value = 2f
        render()
        DocumentToolRegistry.groups.forEachIndexed { index, group ->
            val shelf = rule.onNodeWithTag("dv-shelf-$index").performScrollTo().assertHeightIsAtLeast(48.dp)
            shelf.assertTextContains(label(group.preview))
            shelf.assert(state(R.string.dv_collapsed)).performClick()
            shelf.assert(state(R.string.dv_expanded))
            group.actions.forEach { action ->
                rule.onNodeWithTag("dv-${action.name}").performScrollTo().assertIsDisplayed().assertHasClickAction()
            }
            assertAllTextLayoutsReadable(
                rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true),
                minNonEmptyNodes = group.actions.size + 8,
                requireBoundedWidth = true,
                expectedFontScale = 2f,
            )
            shelf.performScrollTo().performClick()
            shelf.assert(state(R.string.dv_collapsed))
        }
    }

    private fun render() {
        val journal = InMemoryOperationJournal()
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale.value),
                LocalReduceMotion provides true,
            ) {
                juntaFirmaTheme(darkTheme = scale.value > 1f, dynamicColor = false) {
                    Box(Modifier.width(width.value.dp)) {
                        DocumentsScreen(
                            unlocked = unlocked.value,
                            journal = journal,
                            feedback = DocumentFeedback(true) { error("Unexpected signing action") },
                            certificateCard = { CertificateHealthEntry(CertificateUiState.NoCertificate()) },
                            onUnlock = { error("Unexpected unlock") },
                        )
                    }
                }
            }
        }
    }

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun state(id: Int) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label(id))

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, true)
        .assertHeightIsAtLeast(48.dp).assertHasClickAction().getUnclippedBoundsInRoot()
}
