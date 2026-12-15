package dev.junta.firmamobile

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PreferencesCatalogPreferencesStore
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Activity, bundled catalogue and disk-backed preferences; no external portal traffic. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave19CatalogPersistenceE2eTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as JuntaFirmaApplication

    private val repository by lazy {
        val metadata = app.resources.openRawResource(R.raw.public_portal_catalog_v1).bufferedReader().use {
            PublicPortalCatalogParser.parse(it.readText())
        }
        PortalCatalogRepository(BuiltInSiteProfiles.runtimeRegistry, BuiltInSiteProfiles.catalog, metadata)
    }

    @Test fun catalogSurvivesRecreationAtNormalFont() = exercise(1f)

    @Test fun catalogSurvivesRecreationAtDoubleFont() = exercise(2f)

    private fun exercise(fontScale: Float) {
        val previousScale = shell("settings get system font_scale").trim()
        check(previousScale == "null" || previousScale.toFloatOrNull()?.isFinite() == true)
        val previousStore = app.catalogPreferencesStoreForTest
        val directory = File(app.cacheDir, "wave19-catalog-${UUID.randomUUID()}")
        check(directory.mkdir())
        val job = SupervisorJob()
        withCleanup(
            { app.catalogPreferencesStoreForTest = previousStore },
            { closeStoreAndDeleteDirectory(job, directory) },
            { restoreFontScale(previousScale) },
        ) {
            val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
                File(directory, "catalog.preferences_pb")
            }
            val store = PreferencesCatalogPreferencesStore(dataStore)
            val toggleCalls = ConcurrentLinkedQueue<PortalId>()
            app.catalogPreferencesStoreForTest = object : CatalogPreferencesStore by store {
                override suspend fun toggleFavorite(portalId: PortalId) {
                    toggleCalls.add(portalId)
                    store.toggleFavorite(portalId)
                }
            }
            assertEquals(CatalogPreferences(), readPreferences(store))
            shell("settings put system font_scale $fontScale")
            assertEquals(fontScale, shell("settings get system font_scale").trim().toFloat(), 0.01f)
            assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
            ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { sink ->
                withCleanup({ clearProxy() }) {
                    trapTraffic(sink)
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        exerciseCatalog(scenario, store, fontScale, toggleCalls)
                    }
                }
            }
        }
    }

    // Run every cleanup independently, preserving the original test failure.
    private fun withCleanup(vararg cleanup: () -> Unit, block: () -> Unit) {
        var failure: Throwable? = null
        try {
            block()
        } catch (error: Throwable) {
            failure = error
        } finally {
            cleanup.forEach { action ->
                try {
                    action()
                } catch (error: Throwable) {
                    val primary = failure
                    if (primary == null) failure = error
                    else if (primary !== error) primary.addSuppressed(error)
                }
            }
        }
        failure?.let { throw it }
    }

    private fun closeStoreAndDeleteDirectory(job: Job, directory: File) {
        try {
            runBlocking { withTimeout(TIMEOUT) { job.cancelAndJoin() } }
        } catch (error: Throwable) {
            val diagnostic = IllegalStateException(
                "DataStore shutdown failed for ${directory.absolutePath}; " +
                    "directory deletion deferred until owner completion",
                error,
            )
            // The owner may still be writing. Completion includes all its children,
            // so the callback never deletes a directory belonging to an active owner.
            try {
                job.invokeOnCompletion {
                    runCatching { deleteStoreDirectory(directory) }.onFailure {
                        Log.e("Wave19CatalogE2e", "Deferred DataStore directory cleanup failed", it)
                    }
                }
                job.cancel()
            } catch (fallbackError: Throwable) {
                diagnostic.addSuppressed(fallbackError)
            }
            throw diagnostic
        }
        deleteStoreDirectory(directory)
    }

    private fun deleteStoreDirectory(directory: File) {
        check(directory.deleteRecursively()) {
            "Failed to delete DataStore directory ${directory.absolutePath}"
        }
    }

    private fun restoreFontScale(previousScale: String) {
        if (previousScale == "null") shell("settings delete system font_scale")
        else shell("settings put system font_scale ${previousScale.toFloat()}")
        val restored = shell("settings get system font_scale").trim()
        if (previousScale == "null") assertEquals("null", restored)
        else assertEquals(previousScale.toFloat(), restored.toFloat(), 0.01f)
    }

    private fun exerciseCatalog(
        scenario: ActivityScenario<MainActivity>,
        store: PreferencesCatalogPreferencesStore,
        fontScale: Float,
        toggleCalls: ConcurrentLinkedQueue<PortalId>,
    ) {
        enterCatalog(scenario, fontScale)
        chooseRegion()
        addFavorite(AEAT, "AEAT")
        addFavorite(SOCIAL, "Seguridad Social")
        assertFavorites(setOf(AEAT, SOCIAL))
        show("catalog-open-$AEAT").performClick()
        loadLocalPageAndReturn(scenario)
        assertPreferences(store, setOf(PortalId(AEAT), PortalId(SOCIAL)))
        assertCollections(setOf(AEAT, SOCIAL))

        scenario.recreate()
        enterCatalog(scenario, fontScale)
        assertPreferences(store, setOf(PortalId(AEAT), PortalId(SOCIAL)))
        assertCollections(setOf(AEAT, SOCIAL))

        selectFilter("FAVORITES")
        assertOnlyRows(setOf(AEAT, SOCIAL))
        // Resolve the exact filtered row by stable key after the restored viewport settles.
        val list = rule.onNodeWithTag("catalog-list")
        val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        val socialKey = "filtered-portal-$SOCIAL"
        val socialIndex = rule.runOnIdle { indexForKey(socialKey) }
        assertTrue("Missing Social Security favourite", socialIndex >= 0)
        list.performScrollToIndex(socialIndex)
        val star = showFavoriteAction(SOCIAL, R.string.catalog_favorite_remove_description)
        star.assertIsSelected()
        // Invoke exactly once and check the action acknowledgement before waiting for disk.
        star.performSemanticsAction(SemanticsActions.OnClick) { action ->
            assertTrue("Remove favourite action was rejected", action())
        }
        rule.waitForIdle()
        // Keep driving the Compose clock until the filtered collection observes the write.
        try {
            rule.waitUntil(TIMEOUT) {
                val currentIndex = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
                rule.runOnIdle { currentIndex(socialKey) == -1 }
            }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Remove favourite did not update filtered rows; toggle calls=$toggleCalls", failure)
        }
        assertEquals(listOf(PortalId(AEAT), PortalId(SOCIAL), PortalId(SOCIAL)), toggleCalls.toList())
        awaitPreferences(store, setOf(PortalId(AEAT)))
        assertFavorites(setOf(AEAT))
        selectFilter("RECENT")
        show("catalog-open-$AEAT").performClick()
        loadLocalPageAndReturn(scenario)
        assertPreferences(store, setOf(PortalId(AEAT)))

        scenario.recreate()
        enterCatalog(scenario, fontScale)
        assertPreferences(store, setOf(PortalId(AEAT)))
        assertCollections(setOf(AEAT))
    }

    private fun enterCatalog(scenario: ActivityScenario<MainActivity>, fontScale: Float) {
        rule.waitUntil(TIMEOUT) {
            var actual = 0f
            scenario.onActivity { actual = it.resources.configuration.fontScale }
            kotlin.math.abs(actual - fontScale) < 0.01f
        }
        // Warmup and the ordinary home can expose the same tag; only the latter
        // has a scrolling parent and remains mounted while the catalogue opens.
        val homeBrowse = hasTestTag("browse-without-certificate") and hasAnyAncestor(hasScrollAction())
        rule.waitUntil(TIMEOUT) {
            exists("catalog-list") || rule.onAllNodes(homeBrowse).fetchSemanticsNodes().isNotEmpty()
        }
        if (!exists("catalog-list")) {
            rule.onNode(homeBrowse).performScrollTo().assertIsDisplayed().performClick()
        }
        rule.waitUntil(TIMEOUT) { exists("catalog-list") && !exists("catalog-loading") }
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    private fun chooseRegion() {
        show("catalog-region-selector").performClick()
        val name = app.getString(R.string.region_andalusia)
        val pickerMatcher = hasScrollToIndexAction() and !hasTestTag("catalog-list")
        val picker = rule.onNode(pickerMatcher)
        rule.waitUntil(TIMEOUT) {
            runCatching { picker.performScrollToNode(hasText(name)) }.isSuccess
        }
        rule.onNode(hasText(name) and hasAnyAncestor(pickerMatcher)).performClick()
        rule.waitUntil(TIMEOUT) { rule.onAllNodes(pickerMatcher).fetchSemanticsNodes().isEmpty() }
        assertRegion()
    }

    private fun assertRegion() {
        val name = app.getString(R.string.region_andalusia)
        show("catalog-region-selector")
        rule.waitUntil(TIMEOUT) {
            rule.onAllNodes(hasTestTag("catalog-region-selector") and hasText(name))
                .fetchSemanticsNodes().size == 1
        }
        rule.onNode(hasTestTag("catalog-region-selector") and hasText(name)).assertIsDisplayed()
    }

    private fun addFavorite(id: String, query: String) {
        selectFilter("ALL")
        show("public-web-address").performTextReplacement(query)
        // Wait for the search result, not a matching card in the pre-search
        // favourites/recent sections. Both fixture portals are national.
        val list = rule.onNodeWithTag("catalog-list")
        val key = "portal-NATIONAL-$id"
        rule.waitUntil(TIMEOUT) {
            val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
            rule.runOnIdle {
                indexForKey(key) >= 0 && indexForKey("section-FAVORITES") == -1 &&
                    indexForKey("section-RECENT") == -1
            }
        }
        val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        list.performScrollToIndex(rule.runOnIdle { indexForKey(key) })
        showFavoriteAction(id, R.string.catalog_favorite_add_description).performClick()
        // The selected state is represented by the real localized remove action.
        showFavoriteAction(id, R.string.catalog_favorite_remove_description)
        show("public-web-address").performTextReplacement("")
    }

    private fun assertCollections(favorites: Set<String>) {
        selectFilter("ALL")
        assertRegion()
        assertFavorites(favorites)
        selectFilter("RECENT")
        assertOnlyRows(setOf(AEAT))
    }

    private fun assertFavorites(ids: Set<String>) {
        selectFilter("FAVORITES")
        assertOnlyRows(ids)
    }

    private fun assertOnlyRows(ids: Set<String>) {
        // Unlike counting visible nodes, the lazy list's key indices describe the
        // full collection, even when a 200% font puts other rows off screen.
        val list = rule.onNodeWithTag("catalog-list")
        val prefix = listOf("catalog-header", "catalog-search", "catalog-discovery", "catalog-filters")
        val rows = prefix.size until prefix.size + ids.size
        rule.waitUntil(TIMEOUT) {
            val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
            rule.runOnIdle {
                prefix.withIndex().all { (index, key) -> indexForKey(key) == index } &&
                    indexForKey("catalog-footer-copy") == prefix.size + ids.size &&
                    ids.map { indexForKey("filtered-portal-$it") }.toSet() == rows.toSet() &&
                    (SOCIAL in ids || indexForKey("filtered-portal-$SOCIAL") == -1)
            }
        }
        ids.forEach { show("catalog-open-$it").assertIsDisplayed() }
        show("catalog-verification-copy").assertIsDisplayed()
    }

    private fun selectFilter(filter: String) {
        val tag = "catalog-filter-$filter"
        val chip = show(tag).performScrollTo()
        chip.performClick()
        rule.waitUntil(TIMEOUT) {
            rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
                .singleOrNull()?.config?.get(SemanticsProperties.Selected) == true
        }
        chip.assertIsSelected()
    }

    private fun showFavoriteAction(id: String, descriptionRes: Int): androidx.compose.ui.test.SemanticsNodeInteraction {
        val name = repository.portals().single { it.portalId.value == id }.displayName
        val description = app.getString(descriptionRes, name)
        return show(hasTestTag("catalog-favorite-$id") and hasContentDescription(description))
    }

    private fun show(tag: String) = show(hasTestTag(tag))

    private fun show(matcher: SemanticsMatcher): androidx.compose.ui.test.SemanticsNodeInteraction {
        val list = rule.onNodeWithTag("catalog-list")
        val node = rule.onNode(matcher)
        rule.waitUntil(TIMEOUT) {
            // A lazy item can be composed while its target descendant is still
            // outside the viewport (especially the top-aligned star at 200%).
            runCatching {
                list.performScrollToNode(matcher)
                node.performScrollTo().assertIsDisplayed()
            }.isSuccess
        }
        return node.assertIsDisplayed()
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun loadLocalPageAndReturn(scenario: ActivityScenario<MainActivity>) {
        val completed = AtomicBoolean(false)
        val intercepted = AtomicBoolean(false)
        var webView: WebView? = null
        var url = ""
        rule.waitUntil(TIMEOUT) {
            scenario.onActivity { activity ->
                webView = findWebView(activity.window.decorView)
                url = activity.activeBrowserSession?.entryUrl?.toASCIIString().orEmpty()
            }
            webView != null && url.isNotEmpty() && exists("browser_address_label")
        }
        val view = checkNotNull(webView)
        val item = repository.portals().single { it.portalId.value == AEAT }
        assertEquals(checkNotNull(repository.resolveOpenTarget(item)).entryUrl.toASCIIString(), url)
        scenario.onActivity {
            view.stopLoading()
            view.webViewClient = PublicBrowserInstrumentedTest.LocalResponseClient(
                view.webViewClient, url, completed, intercepted,
                "<html><head><title>W19_LOCAL_READY</title></head><body>Local catalogue fixture</body></html>",
            )
            view.loadUrl(url)
        }
        rule.waitUntil(TIMEOUT) {
            var ready = false
            scenario.onActivity {
                ready = view.url == url && view.title == "W19_LOCAL_READY" && view.progress == 100 && view.isShown
            }
            ready && completed.get() && intercepted.get() && exists("browser_address_label") &&
                !exists("browser_loading")
        }
        rule.onNodeWithTag("browser_address_label").assertIsDisplayed()
        // Discard only a duplicate history entry introduced by the fixture reload.
        // A navigation to any other URL is unexpected in this offline scenario.
        scenario.onActivity {
            if (view.canGoBack()) {
                val history = view.copyBackForwardList()
                assertTrue((0 until history.size).all { history.getItemAtIndex(it).url == url })
                view.clearHistory()
            }
        }
        rule.onNodeWithContentDescription(app.getString(R.string.browser_action_back)).performClick()
        rule.waitUntil(TIMEOUT) { exists("catalog-list") }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun readPreferences(store: PreferencesCatalogPreferencesStore) = runBlocking {
        withTimeout(TIMEOUT) { store.preferences(repository.portalIds).first() }
    }

    private fun awaitPreferences(store: PreferencesCatalogPreferencesStore, favorites: Set<PortalId>) {
        awaitPersistedPreferences(store, favorites, "remove favourite")
    }

    private fun awaitPersistedPreferences(
        store: PreferencesCatalogPreferencesStore,
        favorites: Set<PortalId>,
        stage: String,
    ): CatalogPreferences = runBlocking {
        var latest: CatalogPreferences? = null
        try {
            withTimeout(TIMEOUT) {
                store.preferences(repository.portalIds).first {
                    latest = it
                    it.favoritePortalIds == favorites && it.recentPortalIds == listOf(PortalId(AEAT)) &&
                        it.selectedRegion == PortalRegionCode.ANDALUSIA &&
                        it.selectionSource == CatalogRegionSelectionSource.MANUAL
                }
            }
        } catch (failure: TimeoutCancellationException) {
            throw AssertionError(
                "Catalogue persistence at $stage: expected favourites=$favorites; observed=$latest",
                failure,
            )
        }
    }

    private fun assertPreferences(store: PreferencesCatalogPreferencesStore, favorites: Set<PortalId>) {
        val actual = awaitPersistedPreferences(store, favorites, "verify persisted catalogue")
        assertEquals(PortalRegionCode.ANDALUSIA, actual.selectedRegion)
        assertEquals(CatalogRegionSelectionSource.MANUAL, actual.selectionSource)
        assertEquals(favorites, actual.favoritePortalIds)
        assertEquals(listOf(PortalId(AEAT)), actual.recentPortalIds)
    }

    private fun trapTraffic(sink: ServerSocket) {
        val applied = CountDownLatch(1)
        instrumentation.runOnMainSync {
            ProxyController.getInstance().setProxyOverride(
                ProxyConfig.Builder().addProxyRule("127.0.0.1:${sink.localPort}").build(),
                { it.run() }, { applied.countDown() },
            )
        }
        assertTrue(applied.await(5, TimeUnit.SECONDS))
    }

    private fun clearProxy() {
        val cleared = CountDownLatch(1)
        instrumentation.runOnMainSync {
            ProxyController.getInstance().clearProxyOverride({ it.run() }, { cleared.countDown() })
        }
        assertTrue(cleared.await(5, TimeUnit.SECONDS))
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        }

    private companion object {
        const val TIMEOUT = 20_000L
        const val AEAT = "aeat-sede"
        const val SOCIAL = "seguridad-social-sede"
    }
}
