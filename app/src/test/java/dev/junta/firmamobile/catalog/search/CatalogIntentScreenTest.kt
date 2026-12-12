package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogDiscoveryEngine
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h720dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogIntentScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test fun agencyWarningWrapsOnActualCardAndItsSingleTapStillOpensTheOriginalDestination() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val repository = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
        val engine = CatalogDiscoveryEngine(checkNotNull(repository.intentIndex(resources)))
        val aeat = repository.portals().single { it.portalId == PortalId("aeat-sede") }
        fun content(filter: PortalCatalogFilter): PortalCatalogUiState {
            val query = PortalCatalogQuery("modelo 303", filter, favoritePortalIds = setOf(aeat.portalId))
            val view = engine.render(query)
            return PortalCatalogUiState(
                query.searchText, sections = view.sections, filter = filter, intent = view.intent,
                favoritePortalIds = query.favoritePortalIds,
            )
        }
        val state = mutableStateOf(content(PortalCatalogFilter.ALL))
        val opened = mutableListOf<PortalCatalogItem>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        state.value, {}, {}, {}, {}, {}, {}, {}, { opened.add(it) }, {}, {},
                    )
                }
            }
        }

        for (filter in listOf(PortalCatalogFilter.ALL, PortalCatalogFilter.FAVORITES)) {
            rule.runOnIdle { state.value = content(filter) }
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("catalog-open-aeat-sede"))
            val node = rule.onNodeWithTag("catalog-reason-aeat-sede", useUnmergedTree = true)
            node.performScrollTo().assertIsDisplayed()
            val result = mutableListOf<TextLayoutResult>()
            val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
            rule.runOnIdle { assertTrue(action(result)) }
            val layout = result.single()
            val explanation = layout.layoutInput.text.text
            assertTrue(explanation, "modelo 303" in explanation && "no abre el trámite" in explanation)
            assertFalse(explanation, layout.hasVisualOverflow)
            assertEquals(explanation.length, layout.getLineEnd(layout.lineCount - 1))
            rule.onNodeWithTag("catalog-open-aeat-sede").performClick()
        }
        rule.runOnIdle {
            assertEquals(2, opened.size)
            opened.forEach { assertSame(aeat, it) }
            assertEquals(repository.resolveOpenTarget(aeat), repository.resolveOpenTarget(opened.first()))
        }
    }
}
