package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CitizenCatalogLookupTest {
    private val bundle = loadBundledPublicPortalCatalog()
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, bundle,
    )

    @Test fun wholeQuestionsAndTyposFindTheActualCitizenService() {
        val cards = repository.portals().associateBy { it.portalId.value }
        val examples = mapOf(
            "age-sepe-sede-directa" to listOf(
                "¿Cómo pedir el desmpleo?", "unemployemnt benefits", "prestació per desocupacció",
                "langabeiza prestazioa", "subsidio de desemprgeo",
            ),
            "tgss-importass" to listOf("mi vida, labroal", "lan‑bizitza", "my work histroy"),
            "diputacion-cadiz-portal" to listOf("Diputacoin de Cádiz", "diputación / cádiz"),
            "eivissa-sede-electronica" to listOf("sede d’Eivissa"),
        )
        for ((id, phrases) in examples) for (text in phrases) {
            assertSame(text, cards.getValue(id), search(text).firstOrNull())
        }
    }

    @Test fun citizenSearchDoesNotIndexInternalDiagnosticsOrInterpretPartialCodes() {
        for (term in listOf("QA-only", "handoff", "MiniApplet.sign", "TLS", "payload", "endpoint", "pre-sign",
            "CLIENT_TLS_AUTH", "53F", "5301", "1560", "5602", "PR004B", "séde.dgt.gob.es", "https://sede.dgt.gob.es.example")) {
            assertTrue(term, search(term).isEmpty())
        }
        assertEquals("gva-sede", search("15602").single().portalId.value)
        assertEquals("comunidad-madrid-cuenta-digital-carne-joven", search("53F1").single().portalId.value)
        assertEquals("dgt-sede", search("sede.dgt.gob.es").first().portalId.value)
    }

    @Test fun everyCatalogNameAndStableIdKeepsItsOriginalCardAndLaunchBinding() {
        val cards = repository.portals().associateBy { it.portalId }
        assertEquals(bundle.entries.size, cards.size)
        for (entry in bundle.entries) {
            val original = cards.getValue(entry.portalId)
            for (text in listOf(entry.portalId.value, entry.displayName, original.displayName)) {
                val found = search(text)
                assertSame(text, original, found.single { it.portalId == entry.portalId })
                val matched = found.first { it.portalId == entry.portalId }
                assertEquals(text, repository.resolveOpenTarget(original), repository.resolveOpenTarget(matched))
            }
            assertSame(original, search(entry.portalId.value).first())
        }
    }

    @Test fun weightedRecoveryRanksTitleAheadOfOrganisationAndNeverDisplacesAnExactCard() {
        val records = repository.portals().take(3)
        val synthetic = listOf(
            records[0].copy(displayName = "A", organization = "Servicio Municipal"),
            records[1].copy(displayName = "Z Servicio Municipal", organization = "Dirección"),
            records[2].copy(displayName = "Serivcio Municipal", organization = "Delegación"),
        )
        val index = CitizenCatalogSearch(synthetic.map { CatalogDocument(it, emptyList()) })
        assertEquals(listOf(synthetic[1], synthetic[0]), index.find("Servicio / Municipal", null))
        assertEquals(listOf(synthetic[2]), index.find("Serivcio municipal", null))
        assertTrue(index.find("Servicio municipal desconocido", null).isEmpty())
    }

    @Test fun changingTheHiddenEvidenceCannotChangeAnyCitizenResult() {
        val changed = bundle.copy(entries = bundle.entries.map { entry ->
            entry.copy(purpose = "diagnosticacontrol", limitations = "limitacioncontrol")
        })
        val clone = PortalCatalogRepository(BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, changed)
        for (text in listOf("diagnosticacontrol", "limitacioncontrol", "sede", "firma", "certificado", "vida laboral")) {
            val before = search(text).map { it.portalId }
            assertEquals(text, before, clone.portals(PortalCatalogQuery(searchText = text)).map { it.portalId })
        }
    }

    private fun search(text: String) = repository.portals(
        PortalCatalogQuery(searchText = text, selectedRegion = PortalRegionCode.SPAIN),
    )
}
