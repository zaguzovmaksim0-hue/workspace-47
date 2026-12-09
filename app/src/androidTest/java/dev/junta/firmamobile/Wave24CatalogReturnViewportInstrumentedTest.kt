package dev.junta.firmamobile

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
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
        val metadata = app.resources.openRawResource(R.raw.public_portal_catalog_v1).bufferedReader().use {
            PublicPortalCatalogParser.parse(it.readText())
        }
        val repository = PortalCatalogRepository(BuiltInSiteProfiles.runtimeRegistry, BuiltInSiteProfiles.catalog, metadata)
        val regional = repository.portals().filter { it.regionCode == PortalRegionCode.ANDALUSIA }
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
                list.performScrollToIndex(beforeIndex)
                rule.waitForIdle()
                val beforeScroll = scrollPosition()
                assertEquals(beforeIndex.toFloat(), beforeScroll, 0.01f)

                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                rule.waitUntil(TIMEOUT) { !exists("catalog-list") && exists("browse-without-certificate") }
                // Insert a recent section ahead of the saved regional anchor while away.
                store.record(portal.portalId)
                enterCatalog()
                rule.waitUntil(TIMEOUT) {
                    index(anchor) > beforeIndex &&
                        kotlin.math.abs(scrollPosition() - (beforeScroll + index(anchor) - beforeIndex)) < 0.01f
                }
                assertTrue(index(anchor) > beforeIndex)
                list.assertIsDisplayed()
            }
        } finally {
            app.catalogPreferencesStoreForTest = oldStore
            if (oldScale == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $oldScale")
        }
    }

    private fun enterCatalog() {
        rule.waitUntil(TIMEOUT) { exists("catalog-list") || exists("browse-without-certificate") }
        if (!exists("catalog-list")) {
            rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        }
        rule.waitUntil(TIMEOUT) { exists("catalog-list") && !exists("catalog-loading") }
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun index(key: String): Int {
        val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        return rule.runOnIdle { indexForKey(key) }
    }

    private fun scrollPosition(): Float {
        val axis = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        return rule.runOnIdle { axis.value() }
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
            state.value = state.value.copy(recentPortalIds = listOf(portalId))
        }
        override suspend fun recordRecent(portalId: PortalId) = record(portalId)
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
