package dev.junta.firmamobile.ui

import android.webkit.WebView
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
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

    @Test fun compactSiteInfoUsesWidthRemainingAfterHorizontalInsets() {
        for (width in listOf(196, 220, 243, 244, 280, 360)) {
            for ((left, right) in listOf(0 to 0, 8 to 16, 20 to 12)) {
                val total = (width + left + right).dp
                val available = total - left.dp - right.dp
                val show = BrowserViewportPolicy.showCompactSiteInfoButton(true, available)
                assertEquals(width >= 280, show)
                assertFalse(BrowserViewportPolicy.showCompactSiteInfoButton(false, available))
                assertTrue(available - (if (show) 48.dp else 0.dp) >= 196.dp)
            }
        }
        assertFalse(BrowserViewportPolicy.showCompactSiteInfoButton(true, 279.5.dp))
    }

    @Test fun seededCompactShieldNeverConsumesNavigationBudget() {
        val random = Random(0xB112)
        repeat(1_200) {
            val left = random.nextInt(0, 65)
            val right = random.nextInt(0, 65)
            val total = random.nextInt(196 + left + right, 900 + left + right)
            val available = (total - left - right).dp
            val compact = random.nextBoolean()
            val show = BrowserViewportPolicy.showCompactSiteInfoButton(compact, available)
            assertEquals(compact && available >= 280.dp, show)
            assertTrue(available - (if (show) 48.dp else 0.dp) >= 196.dp)
            if (show) assertTrue(available - 48.dp - 196.dp >= 36.dp)
        }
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

    @Test fun narrowCompactToolbarKeepsNavigationAndSiteInfoInOverflow() {
        val width = mutableStateOf(220.dp)
        rule.setContent {
            JuntaFirmaTheme {
                Box(Modifier.width(width.value + 24.dp)) {
                    BrowserLayout(
                        certificateOwner = "Alex",
                        browserInsets = WindowInsets(left = 8.dp, right = 16.dp),
                        imeVisible = true,
                        onBack = {}, onHome = {}, onReload = {}, onChangeCertificate = {},
                        onLockCertificate = {}, onClearCurrentSite = {}, onClearSession = {}, onDeleteAllBrowserData = {},
                    ) { modifier -> Box(modifier) }
                }
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val actions = listOf(R.string.browser_action_back, R.string.browser_action_home,
            R.string.browser_action_reload, R.string.browser_action_more)
        val shield = rule.onNodeWithTag("browser-certificate-site-information")
        for (available in listOf(196, 220, 243, 244, 280, 360)) {
            rule.runOnIdle { width.value = available.dp }
            actions.forEach { res ->
                rule.onNodeWithContentDescription(context.getString(res))
                    .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            }
            if (available >= 280) shield.assertIsDisplayed().assertWidthIsAtLeast(48.dp)
            else shield.assertDoesNotExist()
        }
        rule.runOnIdle { width.value = 220.dp }
        rule.onNodeWithContentDescription(context.getString(R.string.browser_action_more)).performClick()
        rule.onNodeWithText(context.getString(R.string.browser_site_information)).performClick()
        rule.onNodeWithText("Certificate: Alex", substring = true).assertIsDisplayed()
    }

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
