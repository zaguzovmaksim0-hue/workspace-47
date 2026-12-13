package dev.junta.firmamobile

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentDialog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.ClientCertPreferenceClearer
import dev.junta.firmamobile.browser.ClientCertPreferenceCoordinator
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PreferencesCatalogPreferencesStore
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateErrorCode
import dev.junta.firmamobile.certificate.CertificateGateway
import dev.junta.firmamobile.certificate.CertificateLoadResult
import dev.junta.firmamobile.certificate.CertificateSelectionResult
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Real Activity/root callbacks; only Android's WebView is Robolectric's shadow.
 * No copied navigation switch, private-field access, portal traffic or real identity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MainActivityRootNavigationTest {
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val catalogStoreJob = SupervisorJob()
    private lateinit var catalogStoreFile: File
    private lateinit var appearanceFile: File
    private val persistedCatalog = MutableStateFlow<CatalogPreferences?>(null)

    @Before fun launch() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        // Robolectric does not grant this manifest-declared normal permission automatically.
        // Keep MainActivity's real overlay protection enabled, including after recreation.
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            app.checkSelfPermission(Manifest.permission.HIDE_OVERLAY_WINDOWS),
        )
        // Robolectric's ShadowWebView.clearClientCertPreferences is a no-op that never invokes
        // its completion callback; keep the real coordinator barrier but complete the platform
        // clear callback so reopening the browser after exit exercises the real barrier path.
        app.clientCertPreferenceCoordinator = ClientCertPreferenceCoordinator(
            clearer = ClientCertPreferenceClearer { onCleared -> onCleared() },
        )
        // The process-wide preferences delegate can outlive a Robolectric Application/files directory.
        // Keep the real disk-backed store and VM, but give each test its own file and cancellable scope.
        catalogStoreFile = File(app.cacheDir, "root-navigation-${UUID.randomUUID()}.preferences_pb")
        val storeScope = CoroutineScope(catalogStoreJob + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(scope = storeScope) { catalogStoreFile }
        appearanceFile = File(app.cacheDir, "appearance-${UUID.randomUUID()}.preferences_pb")
        app.appearancePreferencesStoreForTest = dev.junta.firmamobile.ui.shell.AppAppearancePreferences(
            PreferenceDataStoreFactory.create(scope = storeScope) { appearanceFile },
        )
        val store = PreferencesCatalogPreferencesStore(dataStore)
        app.catalogPreferencesStoreForTest = store
        val preferences = store.preferences(setOf(PortalId(PAG_PORTAL_ID)))
        persistedCatalog.value = runBlocking { withTimeout(20_000) { preferences.first() } }
        assertEquals(CatalogPreferences(), persistedCatalog.value)
        storeScope.launch { preferences.collect { persistedCatalog.value = it } }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitHome()
    }

    @After fun close() {
        try {
            if (::scenario.isInitialized) scenario.close()
        } finally {
            ApplicationProvider.getApplicationContext<JuntaFirmaApplication>().catalogPreferencesStoreForTest = null
            ApplicationProvider.getApplicationContext<JuntaFirmaApplication>().appearancePreferencesStoreForTest = null
            runBlocking { withTimeout(20_000) { catalogStoreJob.cancelAndJoin() } }
            if (::appearanceFile.isInitialized) appearanceFile.delete()
            if (::catalogStoreFile.isInitialized) catalogStoreFile.delete()
        }
    }

    @Test fun freshStartupShowsCertificateHomeNotCatalogOrBrowser() {
        rule.onNodeWithTag("jfm-home-background").assertIsDisplayed()
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
    }

    @Test fun shellOpensDocumentsAssistantAndMaintenanceAndBackReturnsToHome() {
        rule.onNodeWithTag("shell-tab-Documents").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("v15-documents").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag("v15-health-card").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("shell-tab-Assistant").performClick()
        rule.onNodeWithTag("assistant").assertIsDisplayed()
        systemBack()
        awaitHome()
        rule.onNodeWithTag("shell-settings").performClick()
        rule.onNodeWithTag("shell-maintenance").performScrollTo().performClick()
        rule.onNodeWithTag("v15-maintenance").assertIsDisplayed()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
    }

    @Test fun settingsOfferARealReminderDialogWithoutRequestingPermissionJustToRead() {
        rule.onNodeWithTag("shell-settings").performClick()
        rule.onNodeWithTag("open-certificate-reminder-settings").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("certificate-reminder-close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").assertDoesNotExist()
        rule.onNodeWithTag("open-certificate-reminder-settings").performScrollTo().assertIsDisplayed()
    }

    @Test fun certificateHomeSystemBackFinishesInsteadOfOpeningCatalog() {
        scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
            assertTrue(it.isFinishing)
        }
    }

    @Test fun certificateLessContinueOpensCatalogAndTheHomeTabReplacesRedundantBack() {
        openCatalog()
        rule.onNodeWithContentDescription("Volver al certificado").assertDoesNotExist()
        rule.onNodeWithTag("shell-tab-Home").performClick()
        awaitHome()
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
    }

    @Test fun catalogSystemBackReturnsHomeRatherThanFinishingActivity() {
        openCatalog()
        systemBack()
        awaitHome()
        scenario.onActivity { assertFalse(it.isFinishing) }
    }

    @Test fun certificateHomeSystemBackAfterCatalogReturnFinishesInsteadOfReopeningCatalog() {
        openCatalog()
        rule.onNodeWithTag("shell-tab-Home").performClick()
        awaitHome()
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
        scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
            assertTrue(it.isFinishing)
        }
    }

    @Test fun typedPublicAddressOpensWithoutCertificateAndHomeExitsToCatalog() {
        openPublicBrowser()
        rule.onNodeWithText("Sin certificado desbloqueado").assertIsDisplayed()
        assertCommonConsentNotice("public.example")
        assertBrowserBinding(null)
        assertLoadedUrl(PUBLIC_URL)
        rule.onNodeWithContentDescription("Inicio de la aplicación").performClick()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
        rule.onNodeWithTag("jfm-home-background").assertDoesNotExist()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
    }

    @Test fun invalidPublicAddressStaysInCatalogUntilCorrected() {
        openCatalog()
        rule.onNodeWithTag("public-web-address").performTextReplacement("http://public.example/blocked")
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
        submitPublicAddress()
        assertLoadedUrl(PUBLIC_URL)
    }

    @Test fun primaryPortalOpenUsesTheActiveCatalogProfileWithoutACertificate() {
        findPortal("Ovorion", "junta-andalucia-ovorion")
        rule.onNodeWithTag("catalog-open-junta-andalucia-ovorion").performClick()
        awaitBrowser()
        assertLoadedUrl(OVORION_URL)
        assertBoundProfile("junta-andalucia")
        rule.onNodeWithText("Sin certificado desbloqueado").assertIsDisplayed()
    }

    @Test fun primaryAliasOpensItsBoundProfileAtThePublishedLaunchUrl() {
        findPortal("Punto de Acceso General", "age-pag-reg")
        rule.onNodeWithTag("catalog-open-age-pag-reg").performClick()
        awaitBrowser()
        assertLoadedUrl("https://reg.redsara.es/es/")
        assertBoundProfile("reg-age-redsara")
    }

    @Test fun favoriteFilterOpensTheSameBrowserWithOneTap() {
        val id = PAG_PORTAL_ID
        findPortal("Punto de Acceso General", id)
        val context = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        val portalName = "Punto de Acceso General / Registro Electrónico General"
        val addDescription = context.getString(R.string.catalog_favorite_add_description, portalName)
        val removeDescription = context.getString(R.string.catalog_favorite_remove_description, portalName)
        val starTag = "catalog-favorite-$id"
        val list = rule.onNodeWithTag("catalog-list")
        list.performScrollToNode(hasTestTag(starTag))
        val star = rule.onNodeWithTag(starTag).assertIsDisplayed().assertHasClickAction()
        assertTrue(star.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].contains(addDescription))
        // Exercise the actual button action through the Activity/VM/store, independently of
        // Robolectric's coordinate hit testing after lazy-list scroll. CatalogSimplicityTest
        // separately checks the physical tap on this search result.
        star.performSemanticsAction(SemanticsActions.OnClick) { click ->
            assertTrue("Favorite semantics action was not handled for $id", click())
        }
        awaitPersistedCatalog("favorite $id") { PortalId(id) in it.favoritePortalIds }
        assertTrue(checkNotNull(persistedCatalog.value).recentPortalIds.isEmpty())
        list.assertIsDisplayed()
        rule.waitUntil(20_000) {
            star.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].contains(removeDescription)
        }
        openFromFilter("FAVORITES", id)
        assertLoadedUrl("https://reg.redsara.es/es/")
        assertBoundProfile("reg-age-redsara")
    }

    @Test fun recentFilterReopensTheSameBrowserWithOneTap() {
        val id = PAG_PORTAL_ID
        findPortal("Punto de Acceso General", id)
        rule.onNodeWithTag("catalog-open-$id").performClick()
        awaitBrowser()
        rule.onNodeWithContentDescription("Atrás").performClick()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
        awaitPersistedCatalog("recent $id") { it.recentPortalIds.firstOrNull() == PortalId(id) }
        openFromFilter("RECENT", id)
        assertLoadedUrl("https://reg.redsara.es/es/")
        assertBoundProfile("reg-age-redsara")
    }

    private fun awaitPersistedCatalog(description: String, condition: (CatalogPreferences) -> Boolean) {
        try {
            rule.waitUntil(20_000) {
                // DataStore runs its edit transform on the caller's context (the VM's Main
                // dispatcher). Robolectric pauses the Android looper; advancing Compose's
                // clock alone does not drain work posted there by the IO actor.
                shadowOf(Looper.getMainLooper()).idle()
                persistedCatalog.value?.let(condition) == true
            }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError(
                "Catalog did not persist $description; last observed=${persistedCatalog.value}, " +
                    "fileExists=${catalogStoreFile.exists()}, fileBytes=${catalogStoreFile.length()}",
                timeout,
            )
        }
    }

    private fun openFromFilter(filter: String, portalId: String) {
        val list = rule.onNodeWithTag("catalog-list")
        list.performScrollToNode(hasTestTag("catalog-filter-$filter"))
        val chip = rule.onNodeWithTag("catalog-filter-$filter")
        chip.performScrollTo().performClick()
        rule.waitUntil(20_000) {
            chip.fetchSemanticsNode().config[SemanticsProperties.Selected]
        }
        val tag = "catalog-open-$portalId"
        rule.waitUntil(20_000) {
            runCatching { list.performScrollToNode(hasTestTag(tag)) }.isSuccess
        }
        val open = rule.onNodeWithTag(tag)
        assertFalse(open.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
        open.performClick()
        awaitBrowser()
    }

    @Test fun typingAProfileStartStillOpensASeparatePublicSession() {
        openCatalog()
        rule.onNodeWithTag("public-web-address").performTextReplacement(OVORION_URL)
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        awaitBrowser()
        assertLoadedUrl(OVORION_URL)
        assertCommonConsentNotice("www.juntadeandalucia.es")
        assertBrowserBinding(null)
    }

    @Test fun publicNavigationToAProfileStartKeepsTheSameUnprofiledSession() {
        openPublicBrowser()
        val original = currentBrowser()
        scenario.onActivity {
            original.loadUrl(OVORION_URL)
            original.webViewClient.onPageStarted(original, OVORION_URL, null)
            original.webViewClient.onPageFinished(original, OVORION_URL)
        }
        assertCommonConsentNotice("www.juntadeandalucia.es")
        assertBrowserBinding(null)
        scenario.onActivity { assertSame(original, browser(it)) }
        rule.onNodeWithText("Modo específico del portal").assertDoesNotExist()
    }

    @Test fun browserToolbarBackWithoutHistoryExitsToCatalog() {
        openPublicBrowser()
        scenario.onActivity { assertFalse(browser(it).canGoBack()) }
        rule.onNodeWithContentDescription("Atrás").performClick()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    @Test fun browserSystemBackWithoutHistoryExitsToCatalogThenHome() {
        openPublicBrowser()
        systemBack()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
        systemBack()
        awaitHome()
    }

    @Test fun browserSystemAndToolbarBackWithHistoryStayInTheSameBrowser() {
        openPublicBrowser()
        lateinit var original: WebView
        scenario.onActivity {
            original = browser(it)
            shadowOf(original).setCanGoBack(true)
        }
        systemBack()
        scenario.onActivity {
            assertSame(original, browser(it))
            assertEquals(1, shadowOf(original).goBackInvocations)
            assertFalse(it.isFinishing)
        }
        rule.onNodeWithContentDescription("Atrás").performClick()
        scenario.onActivity {
            assertSame(original, browser(it))
            assertEquals(2, shadowOf(original).goBackInvocations)
            shadowOf(original).setCanGoBack(false)
        }
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
        systemBack()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    @Test fun certificatePanelContinueClosesOnlyPanelAndKeepsBrowserInstance() {
        openPublicBrowser()
        val original = currentBrowser()
        openCertificatePanel()
        rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        rule.onNodeWithTag("jfm-home-background").assertDoesNotExist()
        scenario.onActivity { assertSame(original, browser(it)) }
        assertLoadedUrl(PUBLIC_URL)
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
    }

    @Test fun certificatePanelSystemBackDismissesOnlyPanel() {
        openPublicBrowser()
        val original = currentBrowser()
        openCertificatePanel()
        rule.runOnIdle {
            // Dispatch to the actual dialog window, not the underlying Activity.
            (ShadowDialog.getLatestDialog() as ComponentDialog)
                .onBackPressedDispatcher.onBackPressed()
        }
        rule.onNodeWithTag("jfm-home-background").assertDoesNotExist()
        scenario.onActivity { assertSame(original, browser(it)) }
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
        systemBack()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    @Test fun certificatePanelSystemBackDropsTheOfferedEntriesAndTheHeldPassword() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        val original = app.certificateGateway
        val gateway = SeveralKeysGateway()
        scenario.close()
        app.certificateGateway = gateway
        try {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            awaitHome()
            openPublicBrowser()
            openCertificatePanel()
            rule.onNodeWithContentDescription("Contraseña del certificado").performScrollTo()
                .performTextReplacement("secret")
            rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
            rule.onNodeWithText("Desbloquear certificado").performScrollTo().performClick()
            rule.waitUntil(5_000) {
                rule.onAllNodesWithTag("certificate-entry-chooser").fetchSemanticsNodes().isNotEmpty()
            }
            rule.runOnIdle {
                (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
            }
            rule.onNodeWithTag("jfm-home-background").assertDoesNotExist()

            openCertificatePanel()
            rule.onNodeWithTag("certificate-entry-chooser").assertDoesNotExist()
            rule.onNodeWithContentDescription("Contraseña del certificado").assertExists()
            rule.runOnIdle { assertTrue(gateway.chosen.isEmpty()) }
        } finally {
            scenario.close()
            app.certificateGateway = original
        }
    }

    @Test fun forcedActivityRecreationDoesNotRestoreBrowserDestination() {
        openPublicBrowser()
        scenario.recreate()
        awaitHome()
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
    }

    @Test fun forcedActivityRecreationClosesTheCertificatePanelOverABrowser() {
        openPublicBrowser()
        openCertificatePanel()
        scenario.recreate()
        awaitHome()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        rule.onNodeWithContentDescription("Inicio de la aplicación").assertDoesNotExist()
        scenario.onActivity { assertTrue(webViews(it.window.decorView).isEmpty()) }
    }

    private fun awaitHome() {
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("browse-without-certificate").fetchSemanticsNodes().size == 1
        }
    }

    private fun openCatalog() {
        rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    private fun openPublicBrowser() {
        openCatalog()
        submitPublicAddress()
    }

    private fun submitPublicAddress() {
        rule.onNodeWithTag("public-web-address").performTextReplacement(PUBLIC_URL)
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        awaitBrowser()
    }

    private fun awaitBrowser() {
        rule.onNodeWithContentDescription("Inicio de la aplicación").assertIsDisplayed()
        rule.onNodeWithTag("catalog-list").assertDoesNotExist()
    }

    private fun findPortal(searchText: String, portalId: String) {
        openCatalog()
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag("public-web-address"))
        rule.onNodeWithTag("public-web-address").performTextReplacement(searchText)
        rule.waitUntil(20_000) {
            // Search runs off the UI thread; wait for the actual card, including
            // lazy-list placement, rather than sleeping or assuming query completion.
            runCatching {
                rule.onNodeWithTag("catalog-list").performScrollToNode(
                    hasTestTag("catalog-card-$portalId"),
                )
            }.isSuccess
        }
        rule.onNodeWithTag("catalog-list")
            .performScrollToNode(hasTestTag("catalog-open-$portalId"))
        val open = rule.onNodeWithTag("catalog-open-$portalId")
        assertFalse(open.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
        rule.onNodeWithTag("catalog-favorite-$portalId").assertIsDisplayed()
        rule.onNodeWithTag("catalog-options-$portalId").assertDoesNotExist()
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
    }

    private fun assertBrowserBinding(expected: ProfileId?) {
        scenario.onActivity { activity ->
            assertEquals(expected, checkNotNull(activity.activeBrowserSession).profileId)
        }
    }

    private fun assertBoundProfile(id: String) {
        val profileId = ProfileId(id)
        assertBrowserBinding(profileId)
        assertCommonConsentNotice(checkNotNull(BuiltInSiteProfiles.runtimeRegistry.profile(profileId)).displayName)
    }

    private fun assertCommonConsentNotice(expectedTitle: String) {
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Información del sitio").performClick()
        rule.onNodeWithTag("public-browsing-notice").assertIsDisplayed()
        rule.onNodeWithText("Certificado y firma").assertIsDisplayed()
        rule.onNodeWithTag("browser_profile_title").assertTextEquals(expectedTitle)
        rule.onNodeWithTag("browser-site-information-close").performClick()
    }

    private fun openCertificatePanel() {
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Cambiar certificado").performClick()
        rule.onNodeWithTag("jfm-home-background").assertIsDisplayed()
    }

    private fun systemBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun assertLoadedUrl(expected: String) {
        scenario.onActivity { assertEquals(expected, shadowOf(browser(it)).lastLoadedUrl) }
    }

    private fun currentBrowser(): WebView {
        lateinit var result: WebView
        scenario.onActivity { result = browser(it) }
        return result
    }

    private fun browser(activity: MainActivity): WebView = webViews(activity.window.decorView).single()

    private fun webViews(view: View): List<WebView> = when (view) {
        is WebView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { webViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    private class SeveralKeysGateway : CertificateGateway {
        val chosen = mutableListOf<String>()
        private val reference = StoredCertificateReference(
            Uri.parse("content://documents/several"), "several.p12", "application/x-pkcs12", 100, null,
        )

        override suspend fun currentReference() = reference

        override suspend fun select(uri: Uri): CertificateSelectionResult = error("Not used")

        override suspend fun unlock(password: CharArray): CertificateLoadResult =
            CertificateLoadResult.Failure(CertificateErrorCode.MULTIPLE_PRIVATE_KEYS)

        override suspend fun forget() = Unit

        override suspend fun certificateChoices(password: CharArray) = listOf(1, 2).map {
            CertificateEntryChoice(
                it, CertificateSummary("Titular $it", "Emisor", Instant.EPOCH, Instant.EPOCH), "h$it")
        }

        override suspend fun unlockChosen(password: CharArray, certificateSha256: String): CertificateLoadResult {
            chosen += certificateSha256
            return CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED)
        }
    }

    private companion object {
        const val PAG_PORTAL_ID = "age-pag-reg"
        const val PUBLIC_URL = "https://public.example/characterization"
        const val OVORION_URL = "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/o" +
            "vorion/auth/signInAutcertjs"
    }
}
