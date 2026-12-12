package dev.junta.firmamobile.ui.dnie

import android.content.res.Configuration
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.certificate.dnie.DnieCertificateDates
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReader
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReaderTest
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReport
import dev.junta.firmamobile.certificate.dnie.DnieFailure
import dev.junta.firmamobile.certificate.dnie.DnieLink
import dev.junta.firmamobile.certificate.dnie.DniePace
import dev.junta.firmamobile.certificate.dnie.SyntheticCertificateLink
import dev.junta.firmamobile.certificate.dnie.VectorEntropy
import dev.junta.firmamobile.certificate.dnie.syntheticCan
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.assertAllTextLayoutsReadable
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.ui.withTestFontScale
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h600dp-mdpi")
class DnieCertificateDialogTest {
    @get:Rule val rule = createComposeRule()
    private val orientation = mutableIntStateOf(Configuration.ORIENTATION_PORTRAIT)

    @Test fun keypadToTwoDatesThroughTheProtectedSyntheticCard() = withTestFontScale(2f) {
        val card = SyntheticCertificateLink(DnieCertificateReaderTest.syntheticFiles())
        val reader = UiReader(card = card)
        rule.setContent {
            val scope = rememberCoroutineScope()
            val control = remember {
                DnieTapController(reader, scope, Dispatchers.Unconfined) { link, digits ->
                    DniePace(VectorEntropy()).read(link, digits, DnieCertificateReader::inspect)
                }
            }
            JuntaFirmaTheme { DnieCertificateDialog(control) {} }
        }
        syntheticCan().forEach { digit(it.toInt() - '0'.code) }
        rule.onNodeWithTag("dnie-read").performClick()
        rule.runOnIdle { reader.tap() }
        rule.onNodeWithTag("dnie-auth-dates").performScrollTo().assertTextContains("2028", substring = true)
        rule.onNodeWithTag("dnie-sign-dates").performScrollTo().assertTextContains("2028", substring = true)
        rule.onNodeWithTag("dnie-unverified").performScrollTo().assertIsDisplayed()
        assertTrue(card.done)
        card.assertCleared()
        assertEquals(1, reader.started)
        assertEquals(1, reader.connected)
        assertEquals(1, reader.stopped)
    }

    @Test fun explicitReadAtDoubleScaleDoesNotExposeTheCodeOrSuggestThatTheCardCanSign() = withTestFontScale(2f) {
        val reader = UiReader()
        show(reader)
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithTag("dnie-read").assertIsNotEnabled()
        secureWindow()
        visibleText(12)
        repeat(5) { digit(it) }
        rule.onNodeWithTag("dnie-read").assertIsNotEnabled()
        digit(5)
        assertEquals(0, reader.started)
        rule.onNodeWithText("012345", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("012345", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("dnie-erase").performScrollTo().performClick()
        rule.onNodeWithTag("dnie-read").assertIsNotEnabled()
        digit(5)
        rule.onNodeWithTag("dnie-read").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("dnie-waiting").performScrollTo().assertIsDisplayed()
        secureWindow()
        rule.onNodeWithTag("dnie-read").assertDoesNotExist()
        assertEquals(1, reader.started)
        rule.runOnIdle { reader.tap() }
        rule.onNodeWithTag("dnie-auth-dates").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dnie-sign-dates").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dnie-unverified").performScrollTo().assertIsDisplayed()
        secureWindow()
        rule.onNodeWithText("Caducó", substring = true).assertExists()
        rule.onNodeWithText("Empieza", substring = true).assertExists()
        visibleText(5)
        assertEquals(1, reader.stopped)
        rule.onNodeWithTag("dnie-close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("dnie-unverified").assertDoesNotExist()
    }

    @Test fun handledOrientationChangeEndsTheTapEvenIfActivityNeverPauses() = withTestFontScale(2f) {
        val reader = UiReader()
        show(reader)
        repeat(6) { digit(it) }
        rule.onNodeWithTag("dnie-read").performClick()
        rule.onNodeWithTag("dnie-waiting").assertExists()
        rule.runOnIdle { orientation.intValue = Configuration.ORIENTATION_LANDSCAPE }
        rule.onNodeWithTag("dnie-waiting").assertDoesNotExist()
        rule.runOnIdle { reader.tap() }
        rule.waitForIdle()
        assertEquals(0, reader.connected)
        assertEquals(1, reader.stopped)
    }

    @Test fun lifecyclePauseClosesTheReaderAndIgnoresALateTag() = withTestFontScale(2f) {
        val reader = UiReader()
        val owner = TestOwner()
        show(reader, owner)
        repeat(6) { digit(it) }
        rule.onNodeWithTag("dnie-read").performClick()
        rule.onNodeWithTag("dnie-waiting").assertExists()
        rule.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            reader.tap()
        }
        rule.onNodeWithTag("dnie-waiting").assertDoesNotExist()
        assertEquals(0, reader.connected)
        assertEquals(1, reader.stopped)
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.onNodeWithTag("dnie-read").assertDoesNotExist()
    }

    @Test fun canRejectionGivesNoPinCounterNoRetryAndNoKeyboard() = withTestFontScale(2f) {
        val reader = UiReader()
        show(reader, fail = true)
        repeat(6) { digit(it) }
        rule.onNodeWithTag("dnie-read").performClick()
        rule.runOnIdle { reader.tap() }
        rule.onNodeWithTag("dnie-problem").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("PIN", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("dnie-read").assertDoesNotExist()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        assertEquals(1, reader.started)
        assertEquals(1, reader.stopped)
        visibleText(3)
    }

    @Test fun noReaderMeansNoSecretEntry() = withTestFontScale(2f) {
        show(UiReader(DnieProblem.UNAVAILABLE))
        rule.onNodeWithTag("dnie-problem").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dnie-digit-0").assertDoesNotExist()
        rule.onNodeWithTag("dnie-read").assertDoesNotExist()
        rule.onNodeWithTag("dnie-close").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-rGB-w320dp-h600dp-mdpi")
    fun englishCheckIsReadable() = localised("DNIe dates")

    @Test @Config(qualifiers = "ca-rES-w320dp-h600dp-mdpi")
    fun catalanCheckIsReadable() = localised("Dates del DNIe")

    @Test @Config(qualifiers = "gl-rES-w320dp-h600dp-mdpi")
    fun galicianCheckIsReadable() = localised("Datas do DNIe")

    @Test @Config(qualifiers = "eu-rES-w320dp-h600dp-mdpi")
    fun basqueCheckIsReadable() = localised("NANe-aren datak")

    private fun localised(title: String) = withTestFontScale(2f) {
        val reader = UiReader()
        show(reader)
        rule.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        visibleText(12)
        repeat(6) { digit(it) }
        rule.onNodeWithTag("dnie-read").performClick()
        rule.runOnIdle { reader.tap() }
        rule.onNodeWithTag("dnie-unverified").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dnie-close").assertIsDisplayed()
        visibleText(5)
    }

    private fun show(reader: UiReader, owner: TestOwner = TestOwner(), fail: Boolean = false) {
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                DnieTapController(reader, scope, Dispatchers.Unconfined) { _, digits ->
                    assertTrue(digits.size == 6)
                    if (fail) throw DnieFailure(DnieFailure.Reason.ACCESS_FAILED)
                    DnieCertificateReport(
                        DnieCertificateDates(Instant.EPOCH, Instant.parse("2000-01-01T00:00:00Z")),
                        DnieCertificateDates(Instant.parse("2099-04-10T14:22:00Z"), Instant.parse("2100-12-31T23:00:00Z")),
                    )
                }
            }
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalConfiguration provides Configuration(LocalConfiguration.current).also {
                    it.orientation = orientation.intValue
                },
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                JuntaFirmaTheme { DnieCertificateDialog(controller) {} }
            }
        }
    }

    private fun secureWindow() {
        rule.runOnIdle {
            val window = checkNotNull(ShadowDialog.getLatestDialog().window)
            assertTrue(window.attributes.flags and FLAG_SECURE != 0)
        }
    }

    private fun visibleText(min: Int) {
        assertAllTextLayoutsReadable(
            rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true),
            minNonEmptyNodes = min, expectedFontScale = 2f,
        )
    }

    private fun digit(n: Int) {
        rule.onNodeWithTag("dnie-digit-" + n).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
    }

    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
    }

    private class UiReader(
        override val problem: DnieProblem? = null,
        private val card: DnieLink? = null,
    ) : DnieTapReader {
        var started = 0
        var stopped = 0
        var connected = 0
        private lateinit var onTag: (() -> DnieLink) -> Unit
        override fun start(onTap: (() -> DnieLink) -> Unit): Boolean {
            started++
            onTag = onTap
            return true
        }

        override fun stop() { stopped++ }

        fun tap() {
            onTag {
                connected++
                card ?: object : DnieLink {
                    override fun close() = Unit
                    override fun transfer(command: ByteArray) = error("No physical NFC in this test")
                }
            }
        }
    }
}
