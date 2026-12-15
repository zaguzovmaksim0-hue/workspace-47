package dev.junta.firmamobile

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.CatalogLocationState
import dev.junta.firmamobile.catalog.CatalogUserMessage
import dev.junta.firmamobile.catalog.CatalogViewportEffect
import dev.junta.firmamobile.catalog.catalogViewportPositionKey
import dev.junta.firmamobile.catalog.CatalogViewportState
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogSection
import dev.junta.firmamobile.catalog.PortalCatalogSectionKind
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.FileInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real navigation destroys the catalogue composition. No external website is contacted. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave24CatalogReturnViewportInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as JuntaFirmaApplication
    private val list get() = rule.onNodeWithTag("catalog-list")

    @Test fun restoresRegionalViewportAtNormalFont() = exercise(1f)

    @Test fun restoresRegionalViewportAtDoubleFont() = exercise(2f)

    private fun exercise(fontScale: Float) {
        val oldScale = shell("settings get system font_scale").trim()
        val oldStore = app.catalogPreferencesStoreForTest
        val store = FixtureStore()
        val regional = regionalPortals()
        val portal = regional.first()
        val anchor = "portal-REGION-ES-AN-${portal.portalId.value}"
        try {
            app.catalogPreferencesStoreForTest = store
            shell("settings put system font_scale $fontScale")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                rule.waitUntil(TIMEOUT) {
                    var actual = 0f
                    scenario.onActivity { actual = it.resources.configuration.fontScale }
                    kotlin.math.abs(actual - fontScale) < 0.01f
                }
                enterCatalog()
                rule.waitUntil(TIMEOUT) { index("section-REGION-ES-AN") >= 0 }
                list.performScrollToIndex(index("section-REGION-ES-AN"))
                rule.onNode(hasText(app.getString(R.string.region_andalusia)) and
                    androidx.compose.ui.test.hasClickAction()).performClick()
                rule.waitUntil(TIMEOUT) { index(anchor) >= 0 }
                val beforeIndex = index(anchor)
                val national = index("section-NATIONAL")
                assertTrue(national >= 0 && national < beforeIndex)
                assertEquals(-1, index("section-RECENT"))
                list.performScrollToIndex(beforeIndex)
                rule.waitForIdle()
                val beforeOffset = scrollWithinItem(beforeIndex)
                assertTrue("Expected a non-zero intra-item scroll", beforeOffset > 0)

                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                rule.waitUntil(TIMEOUT) { !exists("catalog-list") && exists("browse-without-certificate") }
                // v15 previews two national rows only while that section is first.
                // One recent plus its heading would replace exactly those two rows,
                // so restoring by stale index would pass. Insert two distinct recents.
                val second = regional[1].portalId
                store.record(second)
                store.record(portal.portalId)
                enterCatalog()
                rule.waitUntil(TIMEOUT) {
                    index(anchor) > beforeIndex &&
                        scrollPosition() == CatalogViewportState.Position(index(anchor), beforeOffset)
                }
                assertEquals(national, index("section-RECENT"))
                assertEquals(national + 1, index("portal-RECENT-${portal.portalId.value}"))
                assertEquals(national + 2, index("portal-RECENT-${second.value}"))
                assertEquals(national + 3, index("section-NATIONAL"))
                assertEquals(beforeIndex + 1, index(anchor))
                assertEquals(CatalogViewportState.Position(index(anchor), beforeOffset), scrollPosition())
                list.assertIsDisplayed()
            }
        } finally {
            app.catalogPreferencesStoreForTest = oldStore
            if (oldScale == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $oldScale")
        }
    }

    @Test
    fun rapidExpansionAndScrollImmediatelyBeforeDisposalPreserveExactViewport() {
        val viewport = CatalogViewportState()
        val keys = List(30) { "row-$it" }
        val expanded = mutableStateOf(emptySet<String>())
        val firstList = LazyListState()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var view: ComposeView
            scenario.onActivity { activity ->
                view = ComposeView(activity)
                activity.setContentView(view)
                view.installViewport(viewport, keys, expanded, firstList)
            }
            rule.onNodeWithTag("viewport-fixture").performScrollToIndex(5)
            rule.waitForIdle()
            val latest = rule.runOnIdle {
                // No yielding to snapshotFlow between these writes and composition disposal.
                expanded.value = setOf("REGION-ES-AN")
                firstList.dispatchRawDelta(23f)
                assertEquals(5, firstList.firstVisibleItemIndex)
                assertTrue(firstList.firstVisibleItemScrollOffset > 0)
                val expected = CatalogViewportState.Snapshot(
                    CatalogViewportState.Anchor(keys[5], firstList.firstVisibleItemScrollOffset),
                    expanded.value,
                )
                view.disposeComposition()
                assertEquals(expected, viewport.peek(viewportContext))
                (view.parent as ViewGroup).removeView(view)
                expected
            }
            val returnedList = LazyListState()
            scenario.onActivity { activity ->
                val returnedView = ComposeView(activity)
                activity.setContentView(returnedView)
                returnedView.installViewport(
                    viewport, keys, mutableStateOf(latest.expanded), returnedList,
                )
            }
            rule.waitUntil(TIMEOUT) {
                rule.runOnIdle {
                    returnedList.firstVisibleItemIndex == 5 &&
                        returnedList.firstVisibleItemScrollOffset == latest.anchor.offset
                }
            }
            rule.runOnIdle { assertEquals(latest, viewport.peek(viewportContext)) }
        }
    }

    @Test
    fun snackbarAndLocationDoNotRescrollAndVanishedAnchorReturnsToTop() {
        val viewport = CatalogViewportState()
        val regional = regionalPortals()
        val section = PortalCatalogSection(PortalCatalogSectionKind.REGION, regional, PortalRegionCode.ANDALUSIA)
        val anchor = "portal-REGION-ES-AN-${regional.first().portalId.value}"
        val saved = viewport.begin(viewportContext)
        viewport.record(saved, CatalogViewportState.Anchor(anchor, 23), setOf("REGION-ES-AN"))
        val state = mutableStateOf(PortalCatalogUiState(sections = listOf(section), viewport = viewport))
        val visible = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
                        if (visible.value) {
                            PortalCatalogScreen(
                                state = state.value,
                                onSearchTextChange = {}, onSelectRegion = {}, onUseLocation = {},
                                onOpenLocationSettings = {}, onOpenAppSettings = {},
                                onDismissLocationMessage = {}, onToggleFavorite = {},
                                onOpenPortal = {}, onBackToCertificate = {},
                                onUserMessageShown = { state.value = state.value.copy(userMessage = null) },
                            )
                        }
                    }
                }
            }
            rule.waitUntil(TIMEOUT) { exists("catalog-list") && index(anchor) >= 0 }
            rule.waitUntil(TIMEOUT) { scrollPosition() == CatalogViewportState.Position(index(anchor), 23) }
            list.performScrollToIndex(index(anchor))
            val offset = scrollWithinItem(index(anchor))
            val current = scrollPosition()
            rule.runOnIdle { state.value = state.value.copy(userMessage = CatalogUserMessage.OPEN_FAILED) }
            rule.waitForIdle()
            assertEquals(current, scrollPosition())
            rule.runOnIdle { state.value = state.value.copy(locationState = CatalogLocationState.LOADING) }
            rule.waitForIdle()
            assertEquals(current, scrollPosition())
            rule.runOnIdle { state.value = state.value.copy(locationState = CatalogLocationState.IDLE) }
            rule.waitForIdle()
            assertEquals(CatalogViewportState.Position(index(anchor), offset), scrollPosition())

            rule.runOnIdle { visible.value = false }
            rule.waitUntil(TIMEOUT) { !exists("catalog-list") }
            rule.runOnIdle {
                assertEquals(anchor, viewport.peek(viewportContext)?.anchor?.key)
                state.value = state.value.copy(sections = emptyList(), userMessage = null)
                visible.value = true
            }
            rule.waitUntil(TIMEOUT) { exists("catalog-list") && index(anchor) == -1 }
            assertEquals(CatalogViewportState.Position(0, 0), scrollPosition())
            list.assertIsDisplayed()
        }
    }

    private fun ComposeView.installViewport(
        viewport: CatalogViewportState,
        keys: List<String>,
        expanded: MutableState<Set<String>>,
        listState: LazyListState,
    ) = setContent {
        CatalogViewportEffect(viewport, viewportContext, expanded, listState) { keys }
        LazyColumn(state = listState, modifier = Modifier.testTag("viewport-fixture")) {
            items(keys, key = { it }) {
                Box(Modifier.fillMaxWidth().height(100.dp))
            }
        }
    }

    private fun regionalPortals() = app.resources.openRawResource(R.raw.public_portal_catalog_v1).bufferedReader().use {
        val metadata = PublicPortalCatalogParser.parse(it.readText())
        PortalCatalogRepository(BuiltInSiteProfiles.runtimeRegistry, BuiltInSiteProfiles.catalog, metadata)
            .portals().filter { it.regionCode == PortalRegionCode.ANDALUSIA }
    }

    private fun scrollWithinItem(index: Int): Int {
        assertEquals(CatalogViewportState.Position(index, 0), scrollPosition())
        list.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
            assertTrue(scrollBy(0f, 37f))
        }
        rule.waitUntil(TIMEOUT) {
            val position = scrollPosition()
            position.index == index && position.offset > 0
        }
        rule.waitForIdle()
        val position = scrollPosition()
        assertEquals(index, position.index)
        assertTrue("Expected a positive intra-item offset", position.offset in 1..100)
        return position.offset
    }

    private fun enterCatalog() {
        // Deferred signing warmup exposes the same tag on a non-scrollable screen.
        // Wait for the ordinary home button so warmup cannot replace it during scrolling.
        val homeBrowse = hasTestTag("browse-without-certificate") and hasAnyAncestor(hasScrollAction())
        rule.waitUntil(TIMEOUT) {
            exists("catalog-list") || rule.onAllNodes(homeBrowse).fetchSemanticsNodes().isNotEmpty()
        }
        if (!exists("catalog-list")) {
            rule.onNode(homeBrowse).performScrollTo().performClick()
        }
        rule.waitUntil(TIMEOUT) { exists("catalog-list") && !exists("catalog-loading") }
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun index(key: String): Int {
        val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        return rule.runOnIdle { indexForKey(key) }
    }

    private fun scrollPosition(): CatalogViewportState.Position {
        val position = list.fetchSemanticsNode().config[catalogViewportPositionKey]
        return rule.runOnIdle { position() }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        }

    private class FixtureStore : CatalogPreferencesStore {
        private val state = MutableStateFlow(CatalogPreferences())
        override fun preferences(validPortalIds: Set<PortalId>) = state
        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource) {
            state.value = state.value.copy(selectedRegion = region, selectionSource = source)
        }
        override suspend fun toggleFavorite(portalId: PortalId) {
            state.value = state.value.copy(favoritePortalIds = state.value.favoritePortalIds + portalId)
        }
        fun record(portalId: PortalId) {
            val recent = listOf(portalId) + (state.value.recentPortalIds - portalId)
            state.value = state.value.copy(recentPortalIds = recent)
        }
        override suspend fun recordRecent(portalId: PortalId) = record(portalId)
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
    }

    private companion object {
        const val TIMEOUT = 20_000L
        val viewportContext = CatalogViewportState.Context(
            "", PortalCatalogFilter.ALL, PortalCatalogRegionScope.ALL, PortalRegionCode.SPAIN,
        )
    }
}
