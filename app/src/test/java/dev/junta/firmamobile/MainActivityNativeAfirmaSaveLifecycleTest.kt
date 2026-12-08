package dev.junta.firmamobile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.browser.BrowserExternalReturnLease
import dev.junta.firmamobile.browser.ClientAuthGrant
import dev.junta.firmamobile.browser.ClientAuthNavigationAuthorizer
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.ui.AfirmaSaveDestination
import dev.junta.firmamobile.ui.AfirmaSavePickerHost
import dev.junta.firmamobile.ui.NativeAfirmaSaveFlow
import dev.junta.firmamobile.ui.SaveExecution
import dev.junta.firmamobile.ui.SavePhase
import java.io.ByteArrayOutputStream
import java.net.URI
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.util.ReflectionHelpers

/**
 * Real MainActivity launcher, registry and lifecycle, with a browser-owner fixture
 * representing an already active legacy TLS grant. The browser admission policy
 * itself is intentionally not relaxed to manufacture this state in a WebView.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityNativeAfirmaSaveLifecycleTest {
    @Test fun savePickerStopAndReturnKeepsTheGrantAndWritesAndRepliesExactlyOnce() = runTest {
        val fixture = Fixture(this)
        try {
            val requestCode = fixture.launchPicker()
            fixture.stop()
            assertNotNull(fixture.clientAuthGrant)
            assertEquals(SavePhase.PICKING, fixture.flow.pending!!.phase)
            fixture.deliver(requestCode)
            runCurrent()
            assertEquals(0, fixture.opens)
            fixture.start()
            runCurrent()
            assertEquals(0, fixture.opens)
            fixture.resume()
            runCurrent()
            assertNotNull(fixture.clientAuthGrant)
            assertEquals(INITIAL_EPOCH, fixture.epoch)
            assertEquals(1, fixture.opens)
            assertEquals(listOf("OK"), fixture.replies)
            assertEquals(AfirmaSaveOutcome.SAVED, fixture.flow.pending!!.outcome)
            assertArrayEquals(PAYLOAD, fixture.output.toByteArray())
            assertFalse(fixture.lease.isValid(fixture.view, fixture.epoch))
            fixture.deliver(requestCode)
            runCurrent()
            assertEquals(1, fixture.opens)
            assertEquals(listOf("OK"), fixture.replies)
        } finally {
            fixture.close()
        }
    }

    @Test fun aSecondUnrelatedStopCannotReuseTheConsumedPickerLease() = runTest {
        val fixture = Fixture(this)
        try {
            val requestCode = fixture.launchPicker()
            fixture.stop()
            fixture.start()
            fixture.resume()
            runCurrent()
            assertNotNull(fixture.clientAuthGrant)
            assertEquals(SavePhase.PICKING, fixture.flow.pending!!.phase)
            assertFalse(fixture.lease.isValid(fixture.view, fixture.epoch))

            // No new app-launched external activity. The old picker is still
            // outstanding, but this stop must revoke the grant and save owner.
            fixture.stop()
            assertNull(fixture.clientAuthGrant)
            assertEquals(INITIAL_EPOCH + 1, fixture.epoch)
            assertNull(fixture.flow.pending)
            fixture.deliver(requestCode)
            fixture.start()
            fixture.resume()
            runCurrent()
            assertEquals(0, fixture.opens)
            assertTrue(fixture.replies.isEmpty())
            assertTrue(fixture.host.ledger.interrupted)
        } finally {
            fixture.close()
        }
    }

    private class Fixture(scope: TestScope) {
        private val app = RuntimeEnvironment.getApplication()
        private val controller = run {
            shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
            Robolectric.buildActivity(MainActivity::class.java).setup()
        }
        private val activity = controller.get()
        val view = WebView(activity)
        val host: AfirmaSavePickerHost = ReflectionHelpers.getField(activity, "nativeSaveHost")
        val lease: BrowserExternalReturnLease<WebView> = ReflectionHelpers.getField(activity, "browserExternalReturn")
        var epoch = INITIAL_EPOCH
            private set
        var clientAuthGrant: ClientAuthGrant? = legacyGrant()
            private set
        var opens = 0
        val replies = mutableListOf<String>()
        val output = ByteArrayOutputStream()
        private var stopped = false
        private var retainedLegacyState = false
        private val destination = object : AfirmaSaveDestination {
            override fun displayName(uri: Uri): String = "receipt.pdf"
            override fun open(uri: Uri): ByteArrayOutputStream {
                opens++
                return output
            }
        }
        val flow = NativeAfirmaSaveFlow(
            scope, destination, host.ledger,
            awaitForeground = {
                activity.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            },
            execution = SaveExecution({ 0L }, StandardTestDispatcher(scope.testScheduler)),
        ) { activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }

        // Mirrors the minimal BrowserScreen legacy-owner boundary, not the
        // WebView/identity admission policy. MainActivity supplies the real lease.
        private val browserObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    stopped = true
                    val expectedReturn = lease.markDeparture(view, epoch)
                    flow.onBackground(expectedReturn)
                    retainedLegacyState = clientAuthGrant != null && expectedReturn
                    if (clientAuthGrant != null && !expectedReturn) revokeLegacy()
                }
                Lifecycle.Event.ON_START -> if (stopped) {
                    stopped = false
                    val returnStillValid = lease.consume(view, epoch)
                    if (!returnStillValid) flow.invalidate()
                    if (retainedLegacyState && !returnStillValid) revokeLegacy()
                    retainedLegacyState = false
                }
                else -> Unit
            }
        }

        init {
            ReflectionHelpers.setField(activity, "currentWebView", view)
            ReflectionHelpers.setField(activity, "currentNavigationEpoch", epoch)
            activity.lifecycle.addObserver(browserObserver)
        }

        fun launchPicker(): Int {
            val endpoint = URI("https://portal.example/store")
            val request = AfirmaSaveInvocation(
                AfirmaSaveDetails.create("https://portal.example", endpoint, mapOf("filename" to "receipt.pdf")),
                "fixture", endpoint, PAYLOAD, AfirmaSaveProtocol.LEGACY,
            )
            assertTrue(flow.offer(request, { epoch == INITIAL_EPOCH }) {
                AfirmaResultTransport { _, _, result ->
                    replies += result
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }
            })
            host.launch(checkNotNull(flow.beginPicker(checkNotNull(flow.pending))))
            val launched = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.intent.action)
            assertTrue(lease.isValid(view, epoch))
            return launched.requestCode
        }

        fun deliver(requestCode: Int) {
            activity.activityResultRegistry.dispatchResult(
                requestCode, Activity.RESULT_OK, Intent().setData(Uri.parse("content://fixture/receipt")),
            )
        }

        fun stop() { controller.pause().stop() }
        fun start() { controller.restart().start() }
        fun resume() { controller.resume() }

        private fun revokeLegacy() {
            clientAuthGrant = null
            epoch++
            flow.invalidate()
            lease.invalidate()
            ReflectionHelpers.setField(activity, "currentNavigationEpoch", epoch)
        }

        fun close() {
            activity.lifecycle.removeObserver(browserObserver)
            flow.invalidate()
            ReflectionHelpers.setField(activity, "currentWebView", null)
            controller.destroy()
            view.destroy()
        }
    }

    private companion object {
        const val INITIAL_EPOCH = 41L
        val PAYLOAD = byteArrayOf(42, 17, 99)

        fun legacyGrant(): ClientAuthGrant {
            val profile = ProfileId("diputacion-valladolid-sede")
            val index = "https://www.sede.diputaciondevalladolid.es/tgauth/login"
            val source = "https://www.sede.diputaciondevalladolid.es/c/portal/cert-login"
            val target = "https://www.sede.diputaciondevalladolid.es:21460/c/portal/cert-login"
            val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
            authorizer.observeTopLevelNavigation(profile, index, source, INITIAL_EPOCH - 1, true)
            authorizer.onTopLevelPageStarted(source, INITIAL_EPOCH)
            return ClientAuthGrant(
                checkNotNull(authorizer.observeTopLevelNavigation(profile, source, target, INITIAL_EPOCH, true)),
                INITIAL_EPOCH,
                FIXTURE_CERTIFICATE_FINGERPRINT,
            )
        }
    }
}

// SHA-256 of bundled fnmt_ac_componentes_informaticos.cer (DER); no key is used by this fixture.
private const val FIXTURE_CERTIFICATE_FINGERPRINT = "8DhCHwfyDWOiDTaR5aF4q4RZ6+VwwWR7dpBVTvI4dqs="
