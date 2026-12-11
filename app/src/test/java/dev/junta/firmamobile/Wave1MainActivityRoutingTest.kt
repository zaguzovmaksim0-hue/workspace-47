package dev.junta.firmamobile

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.ClientCertPreferenceCoordinator
import dev.junta.firmamobile.catalog.PreferencesCatalogPreferencesStore
import dev.junta.firmamobile.signing.share.ShareSignAdmission
import dev.junta.firmamobile.signing.share.ShareSignAdmissionRegistry
import dev.junta.firmamobile.signing.share.ShareSignAdmissionResult
import dev.junta.firmamobile.signing.share.ShareSignDelivery
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.CertificateViewModel
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave1MainActivityRoutingTest {
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val catalogStoreJob = SupervisorJob()
    private lateinit var catalogStoreFile: File
    private val app get() = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()

    @Before
    fun setUp() {
        ShareSignAdmissionRegistry.resetForTest()
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(checkNotNull(app.getSystemService(KeyguardManager::class.java))).setKeyguardLocked(false)
        catalogStoreFile = File(app.cacheDir, "wave1-routing-${UUID.randomUUID()}.preferences_pb")
        val storeScope = CoroutineScope(catalogStoreJob + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(scope = storeScope) { catalogStoreFile }
        app.catalogPreferencesStoreForTest = PreferencesCatalogPreferencesStore(dataStore)
        app.clientCertPreferenceCoordinator = ClientCertPreferenceCoordinator(
            clearer = ClientCertPreferenceClearer { onCleared -> onCleared() },
        )
    }

    @After
    fun tearDown() {
        try {
            if (::scenario.isInitialized) scenario.close()
        } finally {
            app.catalogPreferencesStoreForTest = null
            runBlocking { withTimeout(20_000) { catalogStoreJob.cancelAndJoin() } }
            if (::catalogStoreFile.isInitialized) catalogStoreFile.delete()
            ShareSignAdmissionRegistry.resetForTest()
        }
    }

    @Test(timeout = 45_000)
    fun resolveWave1WidgetActionMapsOnlyKnownWidgetActions() {
        assertEquals(
            Wave1WidgetAction.OPEN_CATALOG,
            resolveWave1WidgetAction(Intent(FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG)),
        )
        assertEquals(
            Wave1WidgetAction.SIGN_PDF,
            resolveWave1WidgetAction(Intent(FirmaStatusWidgetProvider.ACTION_SIGN_PDF)),
        )
        assertNull(resolveWave1WidgetAction(Intent(Intent.ACTION_MAIN)))
        assertNull(resolveWave1WidgetAction(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org"))))
        assertNull(resolveWave1WidgetAction(null))
    }

    @Test(timeout = 45_000)
    fun drainShareSignRequestHandlesEmptyStaleBusyUnavailableAndFresh() {
        var now = 1_000L
        val admission = ShareSignAdmission(
            ttlNanos = TimeUnit.SECONDS.toNanos(30),
            nowNanos = { now },
        )
        assertEquals(ShareSignDrainOutcome.None, drainShareSignRequest(admission, busy = false, unavailable = false))

        assertEquals(ShareSignAdmissionResult.Admitted, admission.admit(sampleShareRequest()))
        assertEquals(
            ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_busy),
            drainShareSignRequest(admission, busy = true, unavailable = false),
        )
        assertFalse(admission.hasPending())

        assertEquals(ShareSignAdmissionResult.Admitted, admission.admit(sampleShareRequest()))
        assertEquals(
            ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_unavailable),
            drainShareSignRequest(admission, busy = false, unavailable = true),
        )

        assertEquals(ShareSignAdmissionResult.Admitted, admission.admit(sampleShareRequest()))
        now += TimeUnit.SECONDS.toNanos(31)
        assertEquals(
            ShareSignDrainOutcome.ToastMessage(R.string.external_afirma_expired),
            drainShareSignRequest(admission, busy = false, unavailable = false),
        )

        assertEquals(ShareSignAdmissionResult.Admitted, admission.admit(sampleShareRequest()))
        val admitted = drainShareSignRequest(admission, busy = false, unavailable = false)
        assertTrue(admitted is ShareSignDrainOutcome.Admitted)
        assertTrue((admitted as ShareSignDrainOutcome.Admitted).request.requiresUserConfirmation)
        assertFalse(admission.hasPending())
    }

    @Test(timeout = 45_000)
    fun coldStartWidgetOpenCatalogNavigatesDirectlyToCatalog() {
        val intent = Intent(app, MainActivity::class.java).setAction(FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG)
        scenario = ActivityScenario.launch(intent)
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("catalog-list").fetchSemanticsNodes().size == 1
        }
        scenario.onActivity { activity ->
            assertEquals(AppDestination.Catalog, currentDestination(activity))
            assertFalse(activity.wave1EntryState.widgetSignPdfRequested)
            assertNull(activity.wave1EntryState.pendingShareSign)
        }
    }

    @Test(timeout = 45_000)
    fun warmWidgetActionsRouteBetweenCatalogAndLocalPdfSigningSafely() {
        launch()
        scenario.onActivity { activity ->
            callOnNewIntent(
                activity,
                Intent(app, MainActivity::class.java).setAction(FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG),
            )
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        scenario.onActivity { activity ->
            assertEquals(AppDestination.Catalog, currentDestination(activity))
            assertFalse(activity.wave1EntryState.widgetSignPdfRequested)
        }

        scenario.onActivity { activity ->
            callOnNewIntent(
                activity,
                Intent(app, MainActivity::class.java).setAction(FirmaStatusWidgetProvider.ACTION_SIGN_PDF),
            )
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        scenario.onActivity { activity ->
            assertEquals(AppDestination.Certificate, currentDestination(activity))
            assertTrue(activity.wave1EntryState.widgetSignPdfRequested)
            assertNull(app.certificateSession.identityForSigning())
        }
    }

    @Test(timeout = 45_000)
    fun coldStartShareSignAdmitsOnceShowsReviewDialogAndClearsOnCancel() {
        assertEquals(ShareSignAdmissionResult.Admitted, ShareSignAdmissionRegistry.current.admit(sampleShareRequest()))
        launch()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("share-sign-review-dialog").fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("share-sign-unlock").assertExists()
        assertSame(ShareSignDelivery.None, ShareSignAdmissionRegistry.current.take())

        rule.onNodeWithTag("share-sign-cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("share-sign-review-dialog").assertDoesNotExist()
        scenario.onActivity { activity ->
            assertNull(activity.wave1EntryState.pendingShareSign)
        }
        assertFalse(ShareSignAdmissionRegistry.current.hasPending())
    }

    @Test(timeout = 45_000)
    fun warmShareSignDeliveryOpensReviewAndRejectsSecondWhileBusy() {
        launch()
        assertEquals(ShareSignAdmissionResult.Admitted, ShareSignAdmissionRegistry.current.admit(sampleShareRequest()))
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        focus()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("share-sign-review-dialog").fetchSemanticsNodes().size == 1
        }

        val second = ShareSignRequest(
            uris = listOf("content://com.example.docs/second.pdf"),
            mimeType = "application/pdf",
            unverifiedSourceLabel = "second.pdf",
            isMultiple = false,
        )
        assertEquals(ShareSignAdmissionResult.Admitted, ShareSignAdmissionRegistry.current.admit(second))
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        focus()

        assertEquals(app.getString(R.string.external_afirma_busy), ShadowToast.getTextOfLatestToast())
        assertEquals(1, rule.onAllNodesWithTag("share-sign-review-dialog").fetchSemanticsNodes().size)
    }

    @Test(timeout = 45_000)
    fun staleShareSignRequestOnlyReportsExpiry() {
        assertEquals(ShareSignAdmissionResult.Admitted, ShareSignAdmissionRegistry.current.admit(sampleShareRequest()))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        launch()
        rule.waitUntil(20_000) {
            ShadowToast.getTextOfLatestToast() == app.getString(R.string.external_afirma_expired)
        }
        rule.onNodeWithTag("share-sign-review-dialog").assertDoesNotExist()
    }

    @Test(timeout = 45_000)
    fun unifiedLocalSigningLeaseBlocksCompetingRoutesAndWidgetNavigation() {
        val entryState = Wave1EntryState()
        val navigation = AppNavigationState()
        navigation.showCatalog()

        assertTrue(entryState.tryAcquireLease("ordinary-local-signing"))
        assertTrue(entryState.isLocalSigningBusy)
        assertFalse(entryState.tryAcquireLease("widget-sign-pdf"))
        entryState.setPickerPending("ordinary-local-signing", true)
        assertTrue(entryState.pickerPending)

        // Wrong owner cannot clear pickerPending or release the lease.
        entryState.setPickerPending("widget-sign-pdf", false)
        entryState.releaseLease("widget-sign-pdf")
        assertTrue(entryState.isLocalSigningBusy)
        assertTrue(entryState.pickerPending)

        // Widget navigation is rejected while ordinary local signing holds the lease.
        applyWave1WidgetNavigation(
            action = Wave1WidgetAction.SIGN_PDF,
            navigation = navigation,
            entryState = entryState,
            isBusy = false,
        )
        assertEquals(AppDestination.Catalog, navigation.destination)
        assertFalse(entryState.widgetSignPdfRequested)

        // Releasing matching owner restores availability.
        entryState.releaseLease("ordinary-local-signing")
        assertFalse(entryState.isLocalSigningBusy)
        assertFalse(entryState.pickerPending)
        assertTrue(entryState.tryAcquireLease("widget-sign-pdf"))
        entryState.releaseLease("widget-sign-pdf")
    }

    @Test(timeout = 45_000)
    fun certificateViewModelFactoryBindsApplicationContextAndSafelyTriggersWidgetUpdate() {
        val extras = MutableCreationExtras().apply {
            set(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY, app)
        }
        val factory = CertificateViewModel.Factory(
            gateway = app.certificateGateway,
            session = app.certificateSession,
            unlockCache = app.certificateUnlockCache,
        )
        val viewModel = factory.create(CertificateViewModel::class.java, extras)
        assertNotNull(ReflectionHelpers.getField<Any?>(viewModel, "widgetApplicationContext"))
        viewModel.forget()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun sampleShareRequest() = ShareSignRequest(
        uris = listOf("content://com.example.docs/contract.pdf"),
        mimeType = "application/pdf",
        unverifiedSourceLabel = "contract.pdf",
        isMultiple = false,
    )

    private fun launch(intent: Intent? = null) {
        scenario = intent?.let { ActivityScenario.launch<MainActivity>(it) }
            ?: ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("browse-without-certificate").fetchSemanticsNodes().size == 1
        }
        focus()
    }

    private fun currentDestination(activity: MainActivity): AppDestination {
        val navigation = ReflectionHelpers.getField<AppNavigationState>(activity, "navigation")
        return navigation.destination
    }

    private fun callOnNewIntent(activity: MainActivity, intent: Intent) {
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onNewIntent",
            ClassParameter.from(Intent::class.java, intent),
        )
    }

    private fun setWindowFocus(decor: View, focused: Boolean) {
        val info = ReflectionHelpers.getField<Any>(decor, "mAttachInfo")
        ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
        ReflectionHelpers.setField(info, "mHasWindowFocus", focused)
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
            activity.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }
}
