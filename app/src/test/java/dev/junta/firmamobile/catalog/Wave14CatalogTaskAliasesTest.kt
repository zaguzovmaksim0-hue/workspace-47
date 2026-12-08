package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave14CatalogTaskAliasesTest {
    private val repository by lazy {
        val profiles = BuiltInSiteProfiles.catalog
        PortalCatalogRepository(SiteProfileRegistry(profiles, BuildTrustPolicy.RELEASE), profiles, loadBundledPublicPortalCatalog())
    }

    private fun search(query: String) = repository.portals(PortalCatalogQuery(searchText = query))

    @Test fun everydayQueriesLeadToBundledCardsNotNewProcedures() {
        val cards = repository.portals().associateBy { it.portalId.value }
        for ((id, terms) in examples) {
            for (term in terms) {
                val results = search(term)
                assertTrue(term, results.isNotEmpty())
                assertEquals(term, id, results.first().portalId.value)
                // Search returns the same immutable card, including profile, destination and support status.
                assertSame(term, cards.getValue(id), results.first())
            }
        }
        assertEquals(setOf("madrid-sede", "sevilla-sede"), search("padrón").take(2).map { it.portalId.value }.toSet())
        assertEquals(setOf("age-sepe-sede-directa", "aeat-sede"), search("cita previa").take(2).map { it.portalId.value }.toSet())
        assertFalse(search("becas").any { it.portalId.value == "educacion-convocatoria-46" })
    }

    @Test fun seededKeyboardVariantsPreserveOrderIdentityAndUniqueness() {
        val random = Random(140515)
        val queries = examples.values.flatten() + listOf("cita previa", "padrón", "padrón Madrid", "tráfico DGT")
        val expected = queries.associateWith { term -> search(term).map { it.portalId } }
        repeat(256) {
            val term = queries.random(random)
            val tokens = term.split(' ').map { token ->
                val spelling = when (random.nextInt(3)) {
                    0 -> Normalizer.normalize(token, Normalizer.Form.NFD)
                    1 -> normalizeCatalogSearch(token)
                    else -> token
                }
                if (random.nextBoolean()) spelling.uppercase(Locale.ROOT) else spelling
            }
            val variant = tokens.joinToString(listOf("\t", "   ", "\u00a0").random(random), " ", " ")
            val actual = search(variant).map { it.portalId }
            assertEquals(variant, expected.getValue(term), actual)
            assertEquals(variant, actual.distinct(), actual)
        }
    }

    @Test fun exactTitleRegionAndDomainBeatAddedVocabularyWithoutDisplacingExistingMatches() {
        val index = CatalogSearchIndex(listOf(
            row("aeat-sede", "A Agencia Tributaria"),
            row("exact-title", "IVA"),
            row("exact-region", "Oficina Z", "IVA"),
            row("incidental", "Administrativa"),
        ))
        assertEquals(listOf("exact-title", "exact-region", "aeat-sede", "incidental"), index.find(" IVA ", null))
        assertEquals(listOf("incidental"), index.find("administrativa", null))
        assertTrue(index.find("iv", null).none { it == "aeat-sede" })
        assertEquals("dgt-sede", search("SEDE.DGT.GOB.ES").first().portalId.value)
        assertTrue(search("sede.dgt.gob.es.example").isEmpty())
    }

    @Test fun municipalQualifiersAndFiltersDoNotLeakAcrossTargets() {
        assertEquals("madrid-sede", search("madRID  PADRON").first().portalId.value)
        assertFalse(search("padrón Madrid").any { it.portalId.value == "sevilla-sede" })
        assertEquals("sevilla-sede", search("IBI Sevilla").first().portalId.value)
        val unseen = CatalogSearchIndex(listOf(row("not-a-town-hall", "Sede municipal")))
        assertTrue(unseen.find("padrón", null).isEmpty())
        val restricted = PortalCatalogQuery(
            searchText = "padrón", filter = PortalCatalogFilter.FAVORITES,
            favoritePortalIds = setOf(PortalId("sevilla-sede")),
        )
        assertEquals(listOf("sevilla-sede"), repository.portals(restricted).map { it.portalId.value })
    }

    private fun row(id: String, name: String, vararg fields: String) =
        CatalogSearchIndex.Row(id, 0, name, listOf(name) + fields, id)

    private companion object {
        val examples = mapOf(
            "dgt-sede" to listOf("puntos", "multas", "carnet", "tráfico"),
            "age-sepe-sede-directa" to listOf("paro", "prestación", "desempleo"),
            "tgss-importass" to listOf("vida laboral", "cotización"),
            "seguridad-social-sede" to listOf("pensiones", "tuss"),
            "aeat-sede" to listOf("renta", "IRPF", "Hacienda", "IVA"),
            "age-fabrica-nacional-de-moneda-y-timbre-real-casa-de-la-moneda-fnmt-rcm" to
                listOf("certificado digital", "certificado FNMT", "CERES"),
            "age-mi-carpeta-ciudadana" to listOf("carpeta ciudadana", "expedientes", "notificaciones", "DEHú"),
            "tenerife-sede-electronica" to listOf("becas"),
            "junta-andalucia-sede" to listOf("becas Junta"),
        )
    }
}
