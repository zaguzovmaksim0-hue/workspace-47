package dev.junta.firmamobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave21SiteInfoFeedbackTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun seededAttemptsAndClipboardContract() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val unavailable = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.CLIPBOARD_SERVICE) null else super.getSystemService(name)
        }
        val random = Random(2105)
        repeat(32) {
            val host = "sede${random.nextInt(100000)}.example.es"
            assertTrue(copyPortalHost(context, host.uppercase(java.util.Locale.ROOT), "Address"))
            var state = SiteInfoCopyFeedback()
            repeat(16) { index ->
                val expectedSuccess = random.nextBoolean()
                val success = copyPortalHost(if (expectedSuccess) context else unavailable, host, "Address")
                assertEquals(expectedSuccess, success)
                state = state.record(success)
                assertEquals(index + 1L, state.attemptId)
                assertEquals(
                    if (success) R.string.wave21_site_info_copied else R.string.wave21_site_info_copy_failed,
                    state.message,
                )
                if (random.nextBoolean()) state = state.copy(message = null)
                for (invalid in listOf("", "https://$host?p=1", "$host/path", "$host#fragment", "user@$host")) {
                    assertFalse(copyPortalHost(context, invalid, "Address"))
                    assertEquals(1, clipboard.primaryClip!!.itemCount)
                    assertEquals(host, clipboard.primaryClip!!.getItemAt(0).text.toString())
                }
            }
            assertNull(SiteInfoCopyFeedback().message)
            assertEquals(0L, SiteInfoCopyFeedback().attemptId)
        }
    }

    @Test
    fun narrowDialogKeepsLabelAndCloseStableAndRestartsFeedback() {
        RuntimeEnvironment.setFontScale(2.0f)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val host = mutableStateOf("sede.example.es")
        val open = mutableStateOf(true)
        clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "untouched"))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2.0f)) {
                JuntaFirmaTheme {
                    if (open.value) BrowserSiteInformationDialog(null, host.value, "Sitio actual") {
                        open.value = false
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        val copy = rule.onNodeWithTag(COPY)
        val close = rule.onNodeWithTag(CLOSE)
        val feedback = rule.onNodeWithTag(FEEDBACK)
        val label = context.getString(R.string.wave12_portal_info_copy)
        val copied = context.getString(R.string.wave21_site_info_copied)
        close.assertIsDisplayed().assertHasClickAction()
        val closeBounds = close.getUnclippedBoundsInRoot()
        copy.performScrollTo().assertIsDisplayed().assertTextEquals(label)
        val bounds = copy.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
        copy.performClick()
        rule.mainClock.advanceTimeBy(100)
        feedback.assertTextEquals(copied)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals("sede.example.es", clipboard.primaryClip!!.getItemAt(0).text.toString())
        rule.mainClock.advanceTimeBy(1800)
        copy.performClick()
        rule.mainClock.advanceTimeBy(1000)
        feedback.assertTextEquals(copied)
        copy.assertTextEquals(label)
        assertEquals(bounds, copy.getUnclippedBoundsInRoot())
        assertEquals(closeBounds, close.getUnclippedBoundsInRoot())
        rule.mainClock.advanceTimeBy(1700)
        feedback.assertTextEquals("")
        copy.performClick()
        rule.mainClock.advanceTimeBy(100)
        feedback.assertTextEquals(copied)
        // Dialog content is a separate Android window. Let the rule synchronize both
        // compositions when changing the host, after the virtual-time assertions.
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { host.value = "other.example.es" }
        rule.waitForIdle()
        feedback.assertTextEquals("")
        copy.assertTextEquals(label)
        rule.runOnIdle { host.value = "https://other.example.es/?private=1" }
        rule.waitForIdle()
        copy.assertDoesNotExist()
        close.assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
        assertEquals("sede.example.es", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    private companion object {
        const val COPY = "browser-site-information-copy"
        const val CLOSE = "browser-site-information-close"
        const val FEEDBACK = "browser-site-information-copy-feedback"
    }
}
