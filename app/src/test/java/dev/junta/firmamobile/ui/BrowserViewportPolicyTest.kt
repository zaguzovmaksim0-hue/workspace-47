package dev.junta.firmamobile.ui

import android.webkit.WebView
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class BrowserViewportPolicyTest {
    @Test fun keyboardClosesBackToThePriorLayoutNotAlwaysToExpanded() {
        fun compact(h: Int, land: Boolean, ime: Boolean, scale: Float = 1f) =
            BrowserViewportPolicy.compact(h, scale, land, ime)
        assertFalse(compact(760, false, false))
        assertTrue(compact(760, false, true))
        assertFalse(compact(760, false, false))
        assertTrue(compact(390, true, false))
        assertTrue(compact(390, true, true))
        assertTrue(compact(390, true, false))
        assertFalse(compact(480, true, false))
        assertFalse(compact(460, true, false))
        assertTrue(compact(460, true, false, scale = 2f))
    }

    @Test fun seededPolicyIsMonotoneUnderHeightAndTextPressure() {
        val random = Random(0xB110)
        repeat(1_200) {
            val h = random.nextInt(1, 1_201)
            val scale = random.nextDouble(0.85, 2.21).toFloat()
            val landscape = random.nextBoolean()
            val compact = BrowserViewportPolicy.compact(h, scale, landscape, imeVisible = false)
            assertTrue(BrowserViewportPolicy.compact(h, scale, landscape, imeVisible = true))
            if (compact) {
                assertTrue(BrowserViewportPolicy.compact(h - 1, scale, landscape, false))
                assertTrue(BrowserViewportPolicy.compact(h, scale + 0.1f, landscape, false))
                assertTrue(BrowserViewportPolicy.compact(h, scale, landscape = true, imeVisible = false))
            } else {
                assertFalse(BrowserViewportPolicy.compact(h + 1, scale, landscape, false))
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class BrowserViewportLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun imeChangesReserveOneBottomInsetAndKeepTheSameWebView() {
        val ime = mutableStateOf(false)
        val counts = IntArray(2)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    certificateOwner = "Alex",
                    browserInsets = WindowInsets(bottom = if (ime.value) 160.dp else 16.dp),
                    imeVisible = ime.value,
                    onBack = {}, onHome = {}, onReload = {}, onChangeCertificate = {},
                    onLockCertificate = {}, onClearCurrentSite = {}, onClearSession = {}, onDeleteAllBrowserData = {},
                ) { modifier ->
                    AndroidView(
                        factory = { context -> WebView(context).also { counts[0]++ } },
                        modifier = modifier.testTag("viewport-web"),
                        onRelease = { counts[1]++; it.destroy() },
                    )
                }
            }
        }
        val strip = rule.onNodeWithTag(BROWSER_BOTTOM_BAR_TAG)
        val web = rule.onNodeWithTag("viewport-web")
        strip.assertIsDisplayed()
        val fullStrip = strip.getUnclippedBoundsInRoot()
        val fullWeb = web.getUnclippedBoundsInRoot()
        rule.runOnIdle { ime.value = true }
        strip.assertDoesNotExist()
        val keyboardWeb = web.getUnclippedBoundsInRoot()
        assertEquals(fullWeb.top, keyboardWeb.top)
        assertEquals(fullStrip.bottom - 160.dp, keyboardWeb.bottom)
        assertTrue(keyboardWeb.bottom >= keyboardWeb.top)
        val info = rule.onNodeWithTag("browser-certificate-site-information")
        info.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("Certificate: Alex", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("browser-site-information-close").performClick()
        rule.runOnIdle { ime.value = false }
        strip.assertIsDisplayed()
        assertEquals(fullWeb, web.getUnclippedBoundsInRoot())
        rule.runOnIdle {
            assertEquals(1, counts[0])
            assertEquals(0, counts[1])
        }
    }
}
