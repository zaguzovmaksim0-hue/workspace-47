package dev.junta.firmamobile

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery
import dev.junta.firmamobile.browser.ExternalHandoff
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MainActivityHardeningTest {
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val app get() = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()

    @Before fun grantOverlayProtection() {
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(checkNotNull(app.getSystemService(KeyguardManager::class.java))).setKeyguardLocked(false)
    }

    @After fun close() {
        if (::scenario.isInitialized) scenario.close()
    }

    @Test fun failedCertificatePickerClearsReturnTokenAndShowsToast() {
        launch()
        val failures = listOf(
            "activity-not-found" to ActivityNotFoundException("no document picker"),
            "security-failure" to SecurityException("picker denied"),
        )
        for ((key, failure) in failures) {
            ShadowToast.reset()
            scenario.onActivity { activity ->
                ReflectionHelpers.setField(activity, "currentWebView", WebView(activity))
                val launcher = activity.activityResultRegistry.register(
                    "test-picker-$key",
                    object : ActivityResultContracts.OpenDocument() {
                        override fun createIntent(context: Context, input: Array<String>): Intent = throw failure
                    },
                ) {}
                try {
                    ReflectionHelpers.callInstanceMethod<Unit>(
                        activity,
                        "launchCertificateDocumentPicker",
                        ClassParameter.from(ActivityResultLauncher::class.java, launcher),
                    )
                    assertNull(ReflectionHelpers.getField<Any?>(activity, "certificateReturnToken"))
                } finally {
                    launcher.unregister()
                }
            }
            assertFalse(app.signingAdmission.portalBusy())
            assertEquals(
                app.getString(R.string.external_handoff_unavailable_title),
                ShadowToast.getTextOfLatestToast(),
            )
        }
    }

    @Test fun externalHandoffIsRejectedWhenWindowLacksFocus() {
        launch()
        scenario.onActivity { activity ->
            setWindowFocus(activity.window.decorView, false)
            activity.onWindowFocusChanged(false)
            requestBrowserHandoff(activity)
            assertNull(pendingHandoff(activity))
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.external_handoff_title)).assertDoesNotExist()
    }

    @Test fun externalHandoffInstallsOverlayGuardAndClearsOnStop() {
        launch()
        scenario.onActivity { activity ->
            requestBrowserHandoff(activity)
            assertNotNull(pendingHandoff(activity))
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.external_handoff_title)).assertExists()
        val dialog = checkNotNull(ShadowDialog.getLatestDialog())
        assertEquals(
            "ConsentWindowGuard",
            checkNotNull(dialog.window).callback?.javaClass?.simpleName,
        )
        scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        scenario.onActivity { activity ->
            assertNull(pendingHandoff(activity))
        }
    }

    @Test fun externalHandoffExpiresAfterTtl() {
        launch()
        scenario.onActivity { activity ->
            requestBrowserHandoff(activity)
            assertNotNull(pendingHandoff(activity))
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.external_handoff_title)).assertExists()
        rule.mainClock.advanceTimeBy(HANDOFF_TTL_ADVANCE_MILLIS)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(HANDOFF_TTL_ADVANCE_MILLIS))
        rule.waitForIdle()
        scenario.onActivity { activity ->
            assertNull(pendingHandoff(activity))
        }
        rule.onNodeWithText(app.getString(R.string.external_handoff_title)).assertDoesNotExist()
    }

    @Test fun expiredExternalHandoffConfirmationDoesNotLaunch() {
        launch()
        scenario.onActivity { activity ->
            requestBrowserHandoff(activity)
            val pending = checkNotNull(pendingHandoff(activity))
            ShadowSystemClock.advanceBy(Duration.ofMillis(HANDOFF_TTL_ADVANCE_MILLIS))
            confirmHandoff(activity, pending)
            assertNull(pendingHandoff(activity))
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }

    @Test fun cancelledExternalHandoffConfirmationDoesNotLaunch() {
        launch()
        var stalePending: Any? = null
        scenario.onActivity { activity ->
            requestBrowserHandoff(activity)
            stalePending = checkNotNull(pendingHandoff(activity))
        }
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.onActivity { activity ->
            assertNull(pendingHandoff(activity))
            confirmHandoff(activity, checkNotNull(stalePending))
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }

    @Test fun staleExternalHandoffConfirmationAfterResumeKeepsCurrentRequest() {
        launch()
        var stalePending: Any? = null
        scenario.onActivity { activity ->
            requestBrowserHandoff(activity)
            stalePending = checkNotNull(pendingHandoff(activity))
        }
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        focus()
        scenario.onActivity { activity ->
            assertNull(pendingHandoff(activity))
            confirmHandoff(activity, checkNotNull(stalePending))
            assertNull(shadowOf(activity).nextStartedActivity)
            requestBrowserHandoff(activity)
            val currentPending = checkNotNull(pendingHandoff(activity))
            confirmHandoff(activity, checkNotNull(stalePending))
            assertSame(currentPending, pendingHandoff(activity))
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }

    @Test fun parkedExternalAfirmaIsConsumedInMultiWindowMode() {
        launch()
        ShadowToast.reset()
        assertTrue(app.externalAfirmaInbox.put(SELECT))
        scenario.onActivity { activity ->
            shadowOf(activity).setInMultiWindowMode(true)
            activity.onMultiWindowModeChanged(true, activity.resources.configuration)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        assertEquals(app.getString(R.string.wave15_afirma_unavailable), ShadowToast.getTextOfLatestToast())
        assertSame(ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
        scenario.onActivity { activity ->
            shadowOf(activity).setInMultiWindowMode(false)
            activity.onMultiWindowModeChanged(false, activity.resources.configuration)
        }
        focus()
        rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
        assertFalse(app.signingAdmission.externalActive)
    }

    @Test fun parkedExternalAfirmaIsConsumedWhenWarmupFails() {
        assumeTrue("Signing warmup injection is debuggable-only", BuildConfig.DEBUG)
        ShadowToast.reset()
        val release = CompletableDeferred<Unit>()
        app.beforeSigningWarmupForTest = {
            release.await()
            error("Synthetic provider failure")
        }
        try {
            launch()
            rule.waitUntil(LAUNCH_TIMEOUT_MILLIS) {
                rule.onAllNodesWithTag("signing-warmup-pending").fetchSemanticsNodes().size == 1
            }
            assertTrue(app.externalAfirmaInbox.put(SELECT))
            assertTrue(app.externalAfirmaInbox.hasPending())
            release.complete(Unit)
            rule.waitUntil(LAUNCH_TIMEOUT_MILLIS) {
                shadowOf(Looper.getMainLooper()).idle()
                ShadowToast.getTextOfLatestToast() == app.getString(R.string.wave15_afirma_unavailable)
            }
            assertSame(ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
            rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
            assertFalse(app.signingAdmission.externalActive)
        } finally {
            release.complete(Unit)
            app.beforeSigningWarmupForTest = null
            app.externalAfirmaInbox.take()
        }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(LAUNCH_TIMEOUT_MILLIS) {
            rule.onAllNodesWithTag("browse-without-certificate").fetchSemanticsNodes().size == 1
        }
        focus()
    }

    private fun requestBrowserHandoff(activity: MainActivity) {
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "requestExternalHandoff",
            ClassParameter.from(ExternalHandoff.Kind::class.java, ExternalHandoff.Kind.BROWSER),
            ClassParameter.from(Uri::class.java, Uri.parse(HANDOFF_URL)),
        )
    }

    private fun confirmHandoff(activity: MainActivity, pending: Any) {
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "confirmExternalHandoff",
            ClassParameter.from(pending.javaClass, pending),
        )
    }

    private fun pendingHandoff(activity: MainActivity): Any? =
        ReflectionHelpers.callInstanceMethod(activity, "getPendingExternalHandoff")

    private fun setWindowFocus(decor: View, focused: Boolean) {
        val info = ReflectionHelpers.getField<Any>(decor, "mAttachInfo")
        ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
        ReflectionHelpers.setField(info, "mHasWindowFocus", focused)
        assertEquals(focused, decor.hasWindowFocus())
        decor.dispatchWindowFocusChanged(focused)
        ReflectionHelpers.callInstanceMethod<Any>(
            decor.viewTreeObserver,
            "dispatchOnWindowFocusChange",
            ClassParameter.from(Boolean::class.javaPrimitiveType, focused),
        )
    }

    private fun focus() {
        scenario.onActivity { activity ->
            setWindowFocus(activity.window.decorView, true)
            assertTrue(activity.hasWindowFocus())
            activity.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private companion object {
        const val HANDOFF_URL = "https://sede.example/tramite"
        const val SELECT = "afirma://selectcert?id=fixture&stservlet=https%3A%2F%2Fstorage.example%2Fstore"
        const val LAUNCH_TIMEOUT_MILLIS = 20_000L
        const val HANDOFF_TTL_ADVANCE_MILLIS = 121_000L
    }
}
