package dev.junta.firmamobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalDiscoveryState
import dev.junta.firmamobile.catalog.PortalGovernmentLevel
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalInventoryStatus
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PublicCatalogStatus
import dev.junta.firmamobile.catalog.PublicPortalCatalog
import dev.junta.firmamobile.catalog.PublicPortalEntry
import dev.junta.firmamobile.catalog.buildFilteredPortalSections
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.SiteProfileCatalog
import dev.junta.firmamobile.profile.SiteProfileRegistry
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import dev.junta.firmamobile.ui.savedCertificatesSection
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Wave14CatalogAndCertsSmokeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun selectingEitherSavedKeyAndCancellingDeletionOnlyEmitsTheRequestedSwitches() {
        val entries = listOf(savedKey("Alfa", 'a'), savedKey("Beta", 'b'))
        val events = mutableListOf<String>()
        withWave14Content({
            var active by remember { mutableStateOf(entries.first()) }
            val actions = SavedCertificatesActions(
                state = SavedCertificatesUiState(entries = entries, activeKey = active),
                onAdd = { events += "add" },
                onSwitch = { active = it; events += "switch:${it.id}" },
                onRemove = { events += "remove:${it.id}" },
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    savedCertificatesSection(CertificateUiState.NoCertificate())
                }
            }
        }) { activity ->
            val expected = mutableListOf<String>()
            for (entry in entries.reversed()) {
                val name = requireNotNull(entry.signingKey).displayName
                val use = activity.getString(R.string.saved_certificate_use_named, name)
                val remove = activity.getString(R.string.saved_certificate_remove_named, name)
                rule.onNodeWithContentDescription(use).performScrollTo().assertIsEnabled().performClick()
                rule.onNodeWithContentDescription(use).assertIsNotEnabled()
                expected += "switch:${entry.id}"
                rule.onNodeWithContentDescription(remove).performScrollTo().performClick()
                rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed()
                rule.onNodeWithTag("cancel-key-deletion").assertIsEnabled().performClick()
                rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
                rule.onNodeWithTag("current-saved-certificate-${entry.id}").performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("saved-certificate-${entry.id}").assertDoesNotExist()
                rule.onNodeWithContentDescription(use).assertIsNotEnabled()
                rule.runOnIdle { assertEquals(expected, events) }
            }
        }
    }

    @Test
    fun searchingThenFilteringShowsAnEmptyStateAndResetRestoresTheCatalog() {
        val repo = fixtureRepository()
        val filters = mutableListOf<PortalCatalogFilter>()
        withWave14Content({ FixtureCatalog(repo, filters::add) }) { activity ->
            show("public-web-address").performTextReplacement("Alfa")
            show("catalog-open-alfa").assertIsDisplayed()
            rule.onNodeWithTag("catalog-open-beta").assertDoesNotExist()
            show("catalog-filter-FAVORITES").performClick()
            show("catalog-filter-FAVORITES").assertIsSelected()
            show("public-web-address").assertTextContains("Alfa")
            val emptyCopy = activity.getString(R.string.catalog_filter_favorites_empty)
            rule.onNodeWithTag("catalog-list").performScrollToNode(hasText(emptyCopy))
            rule.onNodeWithText(emptyCopy).assertIsDisplayed()
            show("catalog-filter-reset").performClick()
            show("catalog-filter-ALL").assertIsSelected()
            // Beta is the only favorite; seeing it now proves the previous search was cleared.
            show("catalog-filter-FAVORITES").performClick()
            show("catalog-open-beta").assertIsDisplayed()
            rule.onNodeWithTag("catalog-open-alfa").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(
                    listOf(PortalCatalogFilter.FAVORITES, PortalCatalogFilter.ALL, PortalCatalogFilter.FAVORITES),
                    filters,
                )
            }
        }
    }

    private fun show(tag: String) = rule.onNodeWithTag(tag).also {
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(tag))
    }

    private fun savedKey(name: String, digit: Char) = StoredCertificateEntry(
        id = "fixture-$digit", revision = 1, reference = null,
        signingKey = StoredSigningKeyReference(
            version = 1, alias = "dev.junta.firmamobile.signing_key_v1." + digit.toString().repeat(32),
            level = StoredKeystoreLevel.TEE, certificateSha256 = digit.toString().repeat(64), displayName = name,
        ),
    )

    private fun fixtureRepository(): PortalCatalogRepository {
        val profiles = SiteProfileCatalog(schemaVersion = 1, catalogVersion = 1, profiles = emptyList())
        val entries = listOf("Alfa", "Beta").map { name ->
            val slug = name.lowercase(java.util.Locale.ROOT)
            PublicPortalEntry(
                portalId = PortalId(slug), inventoryId = null, profileId = null, displayName = name,
                organization = "Fixture", governmentLevel = PortalGovernmentLevel.STATE,
                regionCode = PortalRegionCode.SPAIN, territory = "España", purpose = "Consulta",
                entryUrl = URI("https://$slug.example"), launchUrl = null, observedMechanisms = emptySet(),
                observedSignatureFormats = emptySet(), protocolFamily = "fixture",
                catalogStatus = PublicCatalogStatus.CATALOGED, inventoryStatus = PortalInventoryStatus.BROWSE_ONLY,
                discoveryState = PortalDiscoveryState.REVIEWED, evidenceIds = emptySet(), reviewedOn = null,
                limitations = "",
            )
        }
        return PortalCatalogRepository(
            SiteProfileRegistry(profiles, BuildTrustPolicy.RELEASE), profiles,
            PublicPortalCatalog(schemaVersion = 1, catalogVersion = 1, sourceRevision = "fixture", entries = entries),
        )
    }
}

/** Only input state is local: search, filtering, section grouping and Compose controls are production code. */
@Composable
private fun FixtureCatalog(repo: PortalCatalogRepository, onFilter: (PortalCatalogFilter) -> Unit) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(PortalCatalogFilter.ALL) }
    val query = PortalCatalogQuery(searchText = search, filter = filter, favoritePortalIds = setOf(PortalId("beta")))
    val state = PortalCatalogUiState(
        searchText = search, filter = filter, favoritePortalIds = query.favoritePortalIds,
        sections = buildFilteredPortalSections(repo.portals(query), query),
    )
    PortalCatalogScreen(
        state = state, onSearchTextChange = { search = it }, onSelectFilter = { filter = it; onFilter(it) },
        onSelectRegion = {}, onUseLocation = {}, onOpenLocationSettings = {}, onOpenAppSettings = {},
        onDismissLocationMessage = {}, onToggleFavorite = {}, onBackToCertificate = {}, onUserMessageShown = {},
        onOpenPortal = { error("Searching or changing a filter must not open a portal") },
    )
}
