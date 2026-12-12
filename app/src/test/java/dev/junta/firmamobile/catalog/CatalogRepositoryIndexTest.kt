package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CatalogRepositoryIndexTest {
    private val catalog = loadBundledPublicPortalCatalog()
    private val profiles = BuiltInSiteProfiles.catalog
    private fun repository(mode: BuildTrustPolicy) =
        PortalCatalogRepository(SiteProfileRegistry(profiles, mode), profiles, catalog)

    @Test fun everyRegionAndAccentSearchKeepsPublicOrderingAndMembership() {
        for (mode in listOf(BuildTrustPolicy.QA, BuildTrustPolicy.RELEASE)) {
            val repo = repository(mode); val all = repo.portals()
            assertEquals(192, all.size)
            for (region in listOf(null) + PortalRegionCode.entries)
                for (text in listOf("", "sede", "CÁDIZ", "registro", "universidad", "xxyy-not-found")) {
                val query = PortalCatalogQuery(searchText = text, selectedRegion = region)
                assertEquals("$mode/$region/$text", previous(all, query), repo.portals(query))
            }
        }
    }

    @Test fun allFiltersFavoritesRecentsAndRegionScopesKeepTheirSemantics() {
        val repo = repository(BuildTrustPolicy.QA); val all = repo.portals()
        val favorites = all.take(5).map { it.portalId }.toSet()
        val recent = all.takeLast(6).map { it.portalId }.reversed()
        for (filter in PortalCatalogFilter.entries)
            for (scope in PortalCatalogRegionScope.entries)
                for (region in listOf(null, PortalRegionCode.SPAIN, PortalRegionCode.ANDALUSIA)) {
            val q = PortalCatalogQuery(filter = filter, regionScope = scope, selectedRegion = region,
                favoritePortalIds = favorites, recentPortalIds = recent)
            assertEquals("$filter/$scope/$region", previous(all, q), repo.portals(q))
        }
    }

    @Test fun publicAliasesStaySearchableAndLaunchAuthorityIsNotAPropertyOfTheIndex() {
        val repo = repository(BuildTrustPolicy.QA)
        for (entry in catalog.entries.filter { it.launchUrl != null }) {
            val item =
                repo.portals(PortalCatalogQuery(searchText = entry.displayName))
                    .single { it.portalId == entry.portalId }
            assertEquals(entry.launchUrl, item.destinationUrl)
            assertEquals(item.destinationUrl, repo.resolveOpenTarget(item)!!.entryUrl)
            assertNull(repo.resolveOpenTarget(item.copy(entryUrl = java.net.URI("https://forged.example/"))))
        }
    }

    @Test fun delegatedHostsMatchResolvedTargetsAcrossTrustModes() {
        val delegated = catalog.entries.filterNot { it.entryUrl.host.equals(it.destinationUrl.host, ignoreCase = true) }
        assertTrue(delegated.any { it.portalId.value == "sepe-sede" })
        for (mode in listOf(BuildTrustPolicy.QA, BuildTrustPolicy.RELEASE)) {
            val repo = repository(mode)
            val items = repo.portals().associateBy { it.portalId }
            for (record in delegated.shuffled(Random(20261207))) {
                val item = items.getValue(record.portalId)
                assertEquals(record.displayName, item.displayName)
                assertEquals(record.entryUrl, item.entryUrl)
                assertEquals(record.destinationUrl, item.destinationUrl)
                assertEquals(item.destinationUrl.host, repo.resolveOpenTarget(item)?.entryUrl?.host)
            }
        }
    }

    @Test fun fiveLanguageCitizenVocabularyFindsTheRightPortalWithoutRenamingIt() {
        val repo = repository(BuildTrustPolicy.RELEASE)
        val cases = mapOf(
            "junta-andalucia-carne-joven" to listOf(
                "carné joven", "carnet jove", "youth card", "gazte txartela", "carné xove",
            ),
            "comunidad-madrid-cuenta-digital-carne-joven" to listOf("youth card", "gazte-txartela"),
            "tgss-importass" to listOf("vida laboral", "cotitzacions", "work history", "lan-bizitza", "cotizacións"),
            "age-centro-para-el-desarrollo-tecnologico-industrial-cdti" to listOf(
                "certificado", "certificat digital", "digital certificate",
                "ziurtagiri digitala", "certificado dixital",
            ),
        )
        val byId = repo.portals().associateBy { it.portalId.value }
        val random = Random(20261207)
        for ((id, examples) in cases) for (example in examples.shuffled(random)) {
            val text = example.split(' ').shuffled(random).joinToString("  ").uppercase(Locale.ROOT)
            val found = repo.portals(PortalCatalogQuery(searchText = text))
            assertEquals(example, byId.getValue(id), found.single { it.portalId.value == id })
        }
        // The national credential-recognition form is not a scholarship application.
        val scholarships = repo.portals(PortalCatalogQuery(searchText = "becas"))
        assertTrue(scholarships.none { it.portalId.value == "educacion-convocatoria-46" })
    }

    @Test fun imsersoSearchReflectsBundledConsultationRatherThanPensionProcedures() {
        val id = PortalId("age-instituto-de-mayores-y-servicios-sociales-imserso")
        val entry = catalog.entries.single { it.portalId == id }
        assertTrue(entry.purpose.contains("consulta de solicitudes"))
        assertTrue(catalogSearchAliases(id).isEmpty())
        val unsupported = listOf(
            "pensiones no contributivas", "pensions no contributives", "non-contributory pensions",
            "kotizazio gabeko pentsioak", "pensións non contributivas",
            "pensiones", "pentsioak", "pensións",
        )
        for (mode in listOf(BuildTrustPolicy.QA, BuildTrustPolicy.RELEASE)) {
            val repo = repository(mode)
            val card = repo.portals().single { it.portalId == id }
            for (text in listOf("IMSERSO", "consulta de solicitudes")) {
                assertEquals(card, repo.portals(PortalCatalogQuery(searchText = text)).single { it.portalId == id })
            }
            for (text in unsupported) {
                assertTrue("$mode/$text", repo.portals(PortalCatalogQuery(searchText = text)).none { it.portalId == id })
            }
        }
    }

    @Test fun changedPreferenceCollectionsDoNotReuseAnOutdatedQueryResult() {
        val repo = repository(BuildTrustPolicy.QA); val all = repo.portals()
        val favorites = mutableSetOf(all.first().portalId)
        val q = PortalCatalogQuery(filter = PortalCatalogFilter.FAVORITES, favoritePortalIds = favorites)
        assertEquals(listOf(all.first()), repo.portals(q))
        favorites.clear(); favorites += all.last().portalId
        assertEquals(listOf(all.last()), repo.portals(q))
        assertEquals(192, repo.portals().size)
    }

    @Test fun seededQueriesAndFiltersMatchReferenceIn500Cases() {
        val repo = repository(BuildTrustPolicy.QA)
        val all = repo.portals()
        val random = Random(20261207)
        val words = listOf("sede", "CÁDIZ", "cita", "registro", "firma", "universidad", "missing")
        repeat(500) { case ->
            val tokens = List(random.nextInt(4)) { words.random(random) }
            val query = PortalCatalogQuery(
                searchText = tokens.joinToString(" "),
                selectedRegion = PortalRegionCode.entries.random(random),
                filter = quickCatalogFilters.random(random),
                favoritePortalIds = all.shuffled(random).take(16).map { it.portalId }.toSet(),
                recentPortalIds = all.shuffled(random).take(8).map { it.portalId },
            )
            val actual = repo.portals(query)
            assertEquals("case $case", previous(all, query), actual)
            assertEquals(actual, repo.portals(query.copy(searchText = tokens.shuffled(random).joinToString("  "))))
            val narrower = repo.portals(query.copy(searchText = (tokens + words.random(random)).joinToString(" ")))
            assertTrue(actual.containsAll(narrower))
            assertEquals(actual.size, actual.map { it.portalId }.distinct().size)
        }
    }

    /** Independent search/filter/sort reference, not a call into the new index. */
    @Suppress("CyclomaticComplexMethod")
    private fun previous(all: List<PortalCatalogItem>, q: PortalCatalogQuery): List<PortalCatalogItem> {
        val aliases = catalog.entries.associate { it.portalId to key(it.displayName) }
        val profileNames = profiles.profiles.associate { it.profileId to key(it.displayName) }
        val tokens = key(q.searchText).split(Regex("[\\s\\p{Z}]+")).filter(String::isNotEmpty)
        val found = all.filter { item ->
            val category = when (q.filter) {
                PortalCatalogFilter.ALL -> true
                PortalCatalogFilter.STATE -> item.governmentLevel == PortalGovernmentLevel.STATE
                PortalCatalogFilter.AUTONOMOUS_COMMUNITIES ->
                    item.governmentLevel == PortalGovernmentLevel.AUTONOMOUS_COMMUNITY
                PortalCatalogFilter.LOCAL_ADMINISTRATION ->
                    item.governmentLevel == PortalGovernmentLevel.LOCAL_ADMINISTRATION
                PortalCatalogFilter.UNIVERSITIES -> item.governmentLevel == PortalGovernmentLevel.UNIVERSITY
                PortalCatalogFilter.FAVORITES -> item.portalId in q.favoritePortalIds
                PortalCatalogFilter.RECENT -> item.portalId in q.recentPortalIds
                PortalCatalogFilter.CERTIFICATE_ACCESS -> PortalMechanism.CERTIFICATE_ACCESS in item.observedMechanisms
                PortalCatalogFilter.ELECTRONIC_SIGNATURE ->
                    PortalMechanism.ELECTRONIC_SIGNATURE in item.observedMechanisms
            }
            val region = q.regionScope == PortalCatalogRegionScope.ALL ||
                q.selectedRegion != null && item.regionCode in setOf(PortalRegionCode.SPAIN, q.selectedRegion)
            // Public badges replace diagnostic implementation prose, never hidden QA capabilities.
            val labels = listOfNotNull(
                "firma electrónica".takeIf {
                    PortalMechanism.ELECTRONIC_SIGNATURE in item.observedMechanisms ||
                        PortalServiceCapability.ELECTRONIC_SIGNATURE in item.capabilities
                },
                "certificado".takeIf {
                    PortalMechanism.CERTIFICATE_ACCESS in item.observedMechanisms ||
                        PortalServiceCapability.CERTIFICATE_ACCESS in item.capabilities
                },
            )
            val fields = listOf(item.displayName, item.organization, item.territory).map(::key) + labels.map(::key) +
                aliases.getValue(item.portalId) + listOfNotNull(item.profileId?.let(profileNames::get)) +
                catalogSearchAliases(item.portalId).map(::key)
            category && region && tokens.all { token -> fields.any { token in it } }
        }
        if (q.filter == PortalCatalogFilter.RECENT) {
            val order = q.recentPortalIds.withIndex().associate { it.value to it.index }
            return found.sortedBy { order.getValue(it.portalId) }
        }
        val collator = Collator.getInstance(Locale.forLanguageTag("es-ES")).apply { strength = Collator.PRIMARY }
        fun rank(region: PortalRegionCode) = when {
            q.selectedRegion != null && q.selectedRegion != PortalRegionCode.SPAIN && region == q.selectedRegion -> 0
            region == PortalRegionCode.SPAIN -> if (q.selectedRegion == null) 0 else 1
            else -> 2 + region.ordinal
        }
        return found.sortedWith { a, b ->
            val region = rank(a.regionCode).compareTo(rank(b.regionCode))
            if (region != 0) region else {
                val name = collator.compare(a.displayName, b.displayName)
                if (name != 0) name else a.portalId.value.compareTo(b.portalId.value)
            }
        }
    }
    private fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim()
}
