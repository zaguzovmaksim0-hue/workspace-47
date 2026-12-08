package dev.junta.firmamobile

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Real MainActivity admission of a parked external afirma delivery (ADR 0006). No identity is unlocked, so
 * the consent stays in LOCKED review and nothing can be signed or sent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MainActivityExternalAfirmaTest {
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val app get() = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()

    @Before fun grantOverlayProtection() {
        // Robolectric does not grant this manifest-declared normal permission automatically.
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(checkNotNull(app.getSystemService(KeyguardManager::class.java))).setKeyguardLocked(false)
    }

    @After fun close() {
        if (::scenario.isInitialized) scenario.close()
    }

    @Test fun coldStartShowsTheExternalConsentOnceAndOwnsSigning() {
        assertTrue(app.externalAfirmaInbox.put(SELECT))
        launch()
        awaitConsent()
        rule.onNodeWithTag("external-afirma-warning").assertExists()
        rule.onNodeWithText(app.getString(R.string.native_afirma_locked)).assertExists()
        assertTrue(app.signingAdmission.externalActive)
        assertFalse(app.signingAdmission.tryAcquireExternal(Any()))
        assertSame(ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
    }

    @Test fun warmDeliveryIsAdmittedOnReturnAndCancelSendsNothingThenReleases() {
        launch()
        deliverWarm(SELECT)
        awaitConsent()
        rule.onNodeWithTag("native-afirma-cancel").performClick()
        rule.onNodeWithText(app.getString(R.string.native_afirma_cancelled)).assertExists()
        rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
        assertTrue(app.signingAdmission.externalActive)
        rule.onNodeWithTag("native-afirma-close").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
    }

    @Test fun anExplicitIntentToMainActivityNeverCarriesAnAfirmaRequest() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SELECT)).setClass(app, MainActivity::class.java)
        launch(intent)
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test fun aBusyPortalRejectsTheDeliveryAndKeepsItsOperation() {
        launch()
        val portal = Any()
        val busy = { true }
        app.signingAdmission.registerPortal(portal, busy)
        deliverWarm(SELECT)
        assertEquals(app.getString(R.string.external_afirma_busy), ShadowToast.getTextOfLatestToast())
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
        assertTrue(app.signingAdmission.portalBusy())
        assertSame(ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
        app.signingAdmission.unregisterPortal(portal, busy)
    }

    @Test fun aPendingExternalRequestRefusesASecondDeliveryWithoutReplacingIt() {
        launch()
        deliverWarm(SELECT)
        awaitConsent()
        deliverWarm(SELECT.replace("fixture", "second"))
        assertEquals(app.getString(R.string.external_afirma_busy), ShadowToast.getTextOfLatestToast())
        assertEquals(1, rule.onAllNodesWithTag("native-afirma-consent").fetchSemanticsNodes().size)
        assertTrue(app.signingAdmission.externalActive)
    }

    @Test fun leavingTheAppBeforeConfirmingCancelsTheRequest() {
        launch()
        deliverWarm(SELECT)
        awaitConsent()
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        focus()
        rule.onNodeWithText(app.getString(R.string.native_afirma_cancelled)).assertExists()
        rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
        rule.onNodeWithTag("native-afirma-unlock").assertDoesNotExist()
    }

    @Test fun openingAndClosingCertificatePanelKeepsTheExternalReview() {
        launch()
        deliverWarm(SELECT)
        awaitConsent()
        rule.onNodeWithTag("native-afirma-unlock").performClick()
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        focusDialog()
        assertTrue(app.signingAdmission.externalActive)
        rule.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        awaitConsent()
        rule.onNodeWithText(app.getString(R.string.native_afirma_locked)).assertExists()
        rule.onNodeWithTag("native-afirma-unlock").assertExists()
        rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
        assertTrue(app.signingAdmission.externalActive)
    }

    @Test fun anUnparseableDeliveryIsRejectedAndReleasesAdmission() {
        launch()
        deliverWarm("afirma://unknown-operation?id=x")
        assertEquals(app.getString(R.string.external_afirma_rejected), ShadowToast.getTextOfLatestToast())
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
    }

    @Test fun refusedProtocolsShowDistinctMessagesWithoutUnlockingOrKeepingAdmission() {
        launch()
        val requests = listOf(
            "afirma://sign?fileid=fixture&rtservlet=http%3A%2F%2Fretrieve.example%2Fget" to
                R.string.external_afirma_invalid_request,
            "afirma://websocket?ports=12345&idsession=fixture" to R.string.external_afirma_websocket_unsupported,
            "afirma://signandsave?dat=YQ" to R.string.external_afirma_signandsave_unsupported,
            "afirma://sign?dat=%GG" to R.string.external_afirma_invalid_request,
        )
        for ((uri, message) in requests) {
            deliverWarm(uri)
            assertEquals(app.getString(message), ShadowToast.getTextOfLatestToast())
            rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
            assertFalse(app.signingAdmission.externalActive)
            assertSame(ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
        }
    }

    @Test fun externalIndirectReviewNeedsExplicitFetchAndHoldsAdmissionUntilDismissal() {
        launch()
        deliverWarm("afirma://sign?fileid=fixture&rtservlet=https%3A%2F%2Fretrieve.example%2Fget")
        rule.onNodeWithTag("external-afirma-fetch").assertExists()
        focusDialog()
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertTrue(app.signingAdmission.externalActive)
        rule.onNodeWithTag("external-afirma-fetch-dismiss").performClick()
        rule.onNodeWithTag("external-afirma-fetch").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
    }

    @Test fun aStaleDeliveryOnAnOrdinaryLaunchOnlyReportsExpiry() {
        assertTrue(app.externalAfirmaInbox.put(SELECT))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        launch()
        rule.waitUntil(20_000) {
            ShadowToast.getTextOfLatestToast() == app.getString(R.string.external_afirma_expired)
        }
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
    }

    private fun launch(intent: Intent? = null) {
        scenario = intent?.let { ActivityScenario.launch<MainActivity>(it) }
            ?: ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("browse-without-certificate").fetchSemanticsNodes().size == 1
        }
        focus()
    }

    /** What the trampoline does: park the URI, then the existing task pauses and resumes. */
    private fun deliverWarm(uri: String) {
        assertTrue(app.externalAfirmaInbox.put(uri))
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        focus()
    }

    private fun awaitConsent() {
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("native-afirma-consent").fetchSemanticsNodes().size == 1
        }
        focusDialog()
    }

    // Robolectric's ViewRoot focus callback is not backed by a real window manager.
    // Model its AttachInfo state and dispatch the same view/tree notifications;
    // a bare Activity callback does not change View.hasWindowFocus().
    private fun setWindowFocus(decor: View, focused: Boolean) {
        val info = ReflectionHelpers.getField<Any>(decor, "mAttachInfo")
        ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
        ReflectionHelpers.setField(info, "mHasWindowFocus", focused)
        assertEquals(focused, decor.hasWindowFocus())
        decor.dispatchWindowFocusChanged(focused)
        ReflectionHelpers.callInstanceMethod<Any>(decor.viewTreeObserver, "dispatchOnWindowFocusChange",
            ClassParameter.from(Boolean::class.javaPrimitiveType, focused))
    }

    private fun focus() {
        scenario.onActivity { activity ->
            setWindowFocus(activity.window.decorView, true)
            assertTrue(activity.hasWindowFocus())
            assertTrue(activity.window.decorView.isShown)
            assertEquals(View.VISIBLE, activity.window.decorView.windowVisibility)
            activity.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private fun focusDialog() {
        scenario.onActivity { activity ->
            setWindowFocus(activity.window.decorView, false)
            assertFalse(activity.hasWindowFocus())
            activity.onWindowFocusChanged(false)
            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            assertTrue(dialog.isShowing)
            setWindowFocus(checkNotNull(dialog.window).decorView, true)
            dialog.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private companion object {
        const val SELECT = "afirma://selectcert?id=fixture&stservlet=https%3A%2F%2Fstorage.example%2Fstore"
    }
}
