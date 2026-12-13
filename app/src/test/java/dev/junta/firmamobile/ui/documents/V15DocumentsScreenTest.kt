package dev.junta.firmamobile.ui.documents

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class V15DocumentsScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun lockedSignRoutesToUnlockButLabIsReachableAndDoesNotRunWithEmptyInput() {
        var requests = 0
        val journal = InMemoryOperationJournal()
        rule.setContent {
            val density = Density(LocalDensity.current.density, 2f)
            CompositionLocalProvider(LocalDensity provides density) {
                JuntaFirmaTheme {
                    DocumentsScreen(
                        unlocked = false,
                        journal = journal,
                        feedback = DocumentFeedback(true) { error("No signing") },
                        certificateCard = { Text("Test certificate") },
                        onUnlock = { requests++ },
                    )
                }
            }
        }
        rule.onNodeWithText(label(R.string.dv_sign)).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, requests) }
        rule.onNodeWithTag("dv-COMPRESS").assertDoesNotExist()
        rule.onNodeWithTag("dv-shelf-0").performScrollTo().performClick()
        rule.onNodeWithTag("dv-FIND").assertDoesNotExist()
        rule.onNodeWithTag("dv-COMPRESS").performScrollTo().performClick()
        rule.onNodeWithText(label(R.string.dv_run)).performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(label(R.string.close)).performScrollTo().performClick()
        rule.onNodeWithTag("dv-shelf-1").performScrollTo().performClick()
        rule.onNodeWithTag("dv-COMPRESS").assertDoesNotExist()
        rule.onNodeWithTag("dv-FIND").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun allShelfRowsRemainReachableAndExposeATouchTarget() {
        val activated = mutableListOf<DocumentAction>()
        rule.setContent {
            JuntaFirmaTheme {
                DocumentsScreen(false, InMemoryOperationJournal(), DocumentFeedback(true) {}, {}, {})
            }
        }
        DocumentToolRegistry.groups.forEachIndexed { index, group ->
            rule.onNodeWithTag("dv-shelf-$index").performScrollTo().performClick()
            group.actions.forEach { action ->
                val row = rule.onNodeWithTag("dv-${action.name}").performScrollTo().assertHasClickAction()
                assertTrue(row.getUnclippedBoundsInRoot().height >= 48.dp)
                activated += action
            }
        }
        rule.onNodeWithText(label(R.string.dv_verify)).performScrollTo().performClick()
        rule.onNodeWithTag("dv-more-checks").performScrollTo().performClick()
        DocumentToolRegistry.verification.forEach { action ->
            rule.onNodeWithTag("dv-${action.name}").performScrollTo().assertHasClickAction()
            activated += action
        }
        assertEquals(DocumentAction.entries.toSet(), activated.toSet())
        rule.onNodeWithTag("dv-PAPER").performScrollTo().performClick()
        rule.onNodeWithText(label(R.string.dv_run)).performScrollTo().assertIsNotEnabled()
    }
}
