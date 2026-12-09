package dev.junta.firmamobile.ui

import android.content.Context
import android.os.Looper
import android.webkit.CookieManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave22CookieCompatibilityPresentationTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun compactDoubleFontDialogKeepsActionsAndDisclosureReachable() {
        RuntimeEnvironment.setFontScale(2f)
        val view = TrustedJuntaWebView(context)
        val session = view.thirdPartyCookies
        val admitted = mutableStateOf(true)
        val epoch = mutableStateOf(1L)
        try {
            rule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    JuntaFirmaTheme {
                        rememberCookieCompatibilityMenu(session, { epoch.value }, { admitted.value })?.let {
                            TextButton(onClick = it.onClick, modifier = Modifier.testTag("cookie-menu-fixture")) {
                                Text(stringResource(it.label))
                            }
                        }
                    }
                }
            }
            val menu = rule.onNodeWithTag("cookie-menu-fixture")
            val confirm = rule.onNodeWithTag("cookie-compatibility-confirm")
            val cancel = rule.onNodeWithTag("cookie-compatibility-cancel")
            val toggle = rule.onNodeWithTag("cookie-compatibility-details-toggle")
            val details = rule.onNodeWithTag("cookie-compatibility-details")
            menu.performClick()
            details.assertDoesNotExist()
            for (id in listOf(R.string.wave22_cookie_purpose, R.string.wave22_cookie_effect)) {
                rule.onNodeWithText(context.getString(id)).performScrollTo().assertIsDisplayed()
            }
            toggle.performScrollTo().assertIsDisplayed().performClick()
            details.assertExists()
            confirm.assertIsDisplayed()
            cancel.assertIsDisplayed()
            assertTrue(confirm.getUnclippedBoundsInRoot().height >= 48.dp)
            assertTrue(cancel.getUnclippedBoundsInRoot().height >= 48.dp)
            toggle.performScrollTo().performClick()
            details.assertDoesNotExist()
            cancel.performClick()
            rule.runOnIdle { assertFalse(session.enabled) }
            menu.performClick()
            details.assertDoesNotExist()
            rule.runOnIdle { epoch.value++ }
            confirm.assertDoesNotExist()
            rule.runOnIdle { assertFalse(session.enabled) }
            menu.performClick()
            confirm.assertIsDisplayed()
            rule.runOnIdle { admitted.value = false }
            confirm.assertDoesNotExist()
            rule.runOnIdle { assertFalse(session.enabled) }
        } finally {
            rule.runOnIdle { view.destroy() }
        }
    }

    @Test
    fun admissionPendingAndEpochMatrixPreservesCancellationAndGlobalCleanup() {
        val cookies = CookieManager.getInstance()
        for (admitted in listOf(false, true)) {
            for (pending in listOf(false, true)) {
                for (sameEpoch in listOf(false, true)) {
                    val view = TrustedJuntaWebView(context)
                    try {
                        // Robolectric WebView only records this synthetic URL; no network request.
                        view.loadUrl("https://portal.example/")
                        val session = view.thirdPartyCookies
                        val token = if (pending) session.request(17L) else null
                        val current = if (sameEpoch) 17L else 18L
                        if (!admitted) session.invalidatePending()
                        assertEquals(admitted && pending && sameEpoch,
                            token?.let { session.canConfirm(it, current) } == true)
                        token?.let { session.confirm(it, current) }
                        val enabled = admitted && pending && sameEpoch
                        assertEquals(enabled, session.enabled)
                        cookies.setCookie("https://other.example/", "fixture=1")
                        session.reset()
                        assertFalse(session.enabled)
                        token?.let { session.confirm(it, current) }
                        assertFalse(session.enabled)
                        shadowOf(Looper.getMainLooper()).idle()
                        assertTrue(SessionThirdPartyCookies.admitsNetwork())
                        assertEquals(!enabled, cookies.hasCookies())
                    } finally {
                        view.destroy()
                        shadowOf(Looper.getMainLooper()).idle()
                        cookies.removeAllCookies(null)
                    }
                }
            }
        }
    }
}
