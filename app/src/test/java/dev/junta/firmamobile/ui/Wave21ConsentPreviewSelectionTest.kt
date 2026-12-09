package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp")
class Wave21ConsentPreviewSelectionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun seededUpdatesRetainOnlyAvailableSelectionForSameToken() {
        val random = Random(2101)
        var state = ConsentPreviewSelection(UUID(0, 0))
        repeat(1_000) { iteration ->
            val keys = List(random.nextInt(0, 33)) { random.nextInt(0, 100) }
                .shuffled(random).toSet()
            val token = if (random.nextInt(4) == 0) UUID(0, iteration.toLong() + 1) else state.token
            val expected = if (token == state.token && state.index?.let(keys::contains) == true) {
                state.index
            } else keys.minOrNull()
            state = state.reconcile(token, keys)
            assertEquals(expected, state.index)
            assertEquals(token, state.token)
            assertTrue(if (keys.isEmpty()) state.index == null else state.index?.let(keys::contains) == true)
            if (keys.isNotEmpty() && random.nextBoolean()) {
                state = state.copy(index = keys.random(random))
            }
        }
    }

    @Test fun removedKeyDoesNotResurfaceAndNewTokenStartsAtMinimum() {
        val first = UUID(0, 1)
        val second = UUID(0, 2)
        var state = ConsentPreviewSelection(first, 12)
        state = state.reconcile(first, setOf(12, 3))
        assertEquals(12, state.index)
        state = state.reconcile(first, setOf(8, 3))
        assertEquals(3, state.index)
        state = state.reconcile(first, setOf(12, 3, 8))
        assertEquals(3, state.index)
        state = state.copy(index = 12).reconcile(second, setOf(12, 3))
        assertEquals(3, state.index)
        state = state.reconcile(second, emptySet())
        assertEquals(null, state.index)
        assertTrue(state.hadPdf)
        assertTrue(!state.reconcile(first, emptySet()).hadPdf)
        assertEquals(12, state.reconcile(second, setOf(12)).index)
    }

    @Test fun narrowSpanishReviewAtDoubleScaleKeepsSelectionAndActionsReachable() {
        val first = UUID(0, 1)
        val pending = mutableStateOf(prompt(first, listOf(38, 0, 12, 4)))
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    NativeAfirmaConsentDialog(pending.value, {}, {}, {}, {})
                }
            }
        }
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
        rule.waitForIdle()
        assertCurrent(0)
        rule.onNodeWithTag("native-pdf-prev").assertIsNotEnabled()
        click("native-pdf-next")
        assertCurrent(4)
        click("native-pdf-choose")
        rule.onNodeWithTag("native-pdf-option-4").performScrollTo().assertIsSelected()
        click("native-pdf-option-38")
        assertCurrent(38)
        rule.onNodeWithTag("native-pdf-next").assertIsNotEnabled()
        rule.runOnIdle { pending.value = prompt(first, listOf(38, 2, 9)) }
        assertCurrent(38)
        rule.runOnIdle { pending.value = prompt(first, listOf(9, 2)) }
        assertCurrent(2)
        rule.runOnIdle { pending.value = prompt(first, listOf(38, 9, 2)) }
        assertCurrent(2)
        click("native-pdf-next")
        assertCurrent(9)
        rule.runOnIdle { pending.value = prompt(UUID(0, 2), listOf(38, 9, 2)) }
        assertCurrent(2)
        rule.runOnIdle { pending.value = prompt(first, listOf(9)) }
        rule.onNodeWithTag("native-pdf-selector").assertDoesNotExist()
        rule.onNodeWithTag("pdf-preview-unavailable").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { pending.value = prompt(first, emptyList()) }
        rule.onNodeWithTag("native-pdf-selector").assertDoesNotExist()
        rule.onNodeWithTag("pdf-preview-unavailable").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { pending.value = prompt(UUID(0, 3), emptyList()) }
        rule.onNodeWithTag("pdf-preview-unavailable").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
        rule.onNodeWithTag("native-afirma-confirm").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed().assertIsEnabled()
    }

    private fun assertCurrent(index: Int) {
        val expected = RuntimeEnvironment.getApplication()
            .getString(R.string.wave21_consent_pdf_current, index + 1)
        rule.onNodeWithTag("native-pdf-choose").performScrollTo().assertIsDisplayed().assertTextEquals(expected)
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun prompt(token: UUID, indices: List<Int>) = AfirmaConsentPrompt(
        token = token,
        details = AfirmaConsentDetails("https://portal.example", "https://firma.example",
            "batch", "Batch", "SHA256withRSA", 128, null, batchItems = 40),
        phase = AfirmaConsentPhase.REVIEW, certificateOwner = "Demo", problem = null,
        pdfPreviews = indices.associateWith { null },
    )
}
