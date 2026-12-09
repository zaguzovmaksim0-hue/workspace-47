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
    private val catalog by lazy { loadBundledPublicPortalCatalog() }
    private val repository by lazy {
        val profiles = BuiltInSiteProfiles.catalog
        PortalCatalogRepository(SiteProfileRegistry(profiles, BuildTrustPolicy.RELEASE), profiles, catalog)
    }

    private fun search(query: String) = repository.portals(PortalCatalogQuery(searchText = query))

    @Test fun everydayQueriesLeadToBundledCardsNotNewProcedures() {
        val cards = repository.portals().associateBy { it.portalId.value }
        for ((id, terms) in examples) {
            for (term in terms) {
                val results = search(term)
                assertTrue(term, results.isNotEmpty())
                // Search returns the same immutable card, including profile, destination and support status.
                assertSame(term, cards.getValue(id), results.single { it.portalId.value == id })
            }
        }
    }

    @Test fun everyAliasHasAnAuditedBundledDestination() {
        val entries = catalog.entries.associateBy { it.portalId.value }
        val expected = examples.flatMap { (id, terms) ->
            terms.map { normalizeCatalogSearch(it).split(' ').toSet() to id }
        }.toSet()
        val actual = CatalogTaskAliases.taskIntents.flatMap { intent ->
            entries.keys.filter { intent.matches(it, intent.words.toList(), emptyList()) }
                .map { intent.words to it }
        }
        assertEquals(expected, actual.toSet())
        assertEquals(expected.size, actual.size)
        assertEquals(expected.size, CatalogTaskAliases.taskIntents.size)

        val sepe = entries.getValue("age-sepe-sede-directa")
        assertEquals("https://sede.sepe.gob.es/", sepe.entryUrl.toString())
        assertTrue(sepe.purpose.contains("prestación o subsidio por desempleo"))
        val importass = entries.getValue("tgss-importass")
        assertEquals(
            "https://portal.seg-social.gob.es/wps/myportal/importass/importass/personal/",
            importass.entryUrl.toString(),
        )
        assertTrue(importass.purpose.contains("Acceso al Área personal"))
        val carpeta = entries.getValue("age-mi-carpeta-ciudadana")
        assertEquals("https://carpetaciudadana.gob.es/", carpeta.entryUrl.toString())
        assertTrue(carpeta.purpose.contains("expedientes y notificaciones"))
    }

    @Test fun unrelatedTasksNeverGetSyntheticMatches() {
        for ((id, terms) in removed) {
            val index = CatalogSearchIndex(listOf(row(id, "Unrelated")))
            for (term in terms) {
                assertTrue("$id / $term", index.find(term, null).isEmpty())
            }
        }
        assertTrue(catalogSearchAliases(PortalId("aeat-sede")).isEmpty())
        assertTrue(catalogSearchAliases(PortalId("tenerife-sede-electronica")).isEmpty())
        assertFalse(search("becas").any { it.portalId.value == "educacion-convocatoria-46" })
    }

    @Test fun seededKeyboardVariantsPreserveOrderIdentityAndUniqueness() {
        val random = Random(140515)
        val queries = examples.values.flatten() + removed.values.flatten() + listOf("padrón Madrid", "tráfico DGT")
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
            row("age-sepe-sede-directa", "A SEPE"),
            row("exact-title", "Paro"),
            row("exact-region", "Z Oficina", "Paro"),
            row("incidental", "Amparo"),
        ))
        assertEquals(listOf("exact-title", "exact-region", "age-sepe-sede-directa", "incidental"), index.find(" PARO ", null))
        assertEquals(listOf("incidental"), index.find("amparo", null))
        assertTrue(index.find("par", null).none { it == "age-sepe-sede-directa" })
        assertEquals("dgt-sede", search("SEDE.DGT.GOB.ES").first().portalId.value)
        assertTrue(search("sede.dgt.gob.es.example").isEmpty())
    }

    @Test fun qualifiersAndFiltersDoNotLeakAcrossTargets() {
        assertFalse(search("padrón Madrid").any { it.portalId.value == "sevilla-sede" })
        assertFalse(search("IBI Sevilla").any { it.portalId.value == "madrid-sede" })
        val unseen = CatalogSearchIndex(listOf(row("not-a-town-hall", "Sede municipal")))
        assertTrue(unseen.find("padrón", null).isEmpty())
        val restricted = PortalCatalogQuery(
            searchText = "paro", filter = PortalCatalogFilter.FAVORITES,
            favoritePortalIds = setOf(PortalId("age-sepe-sede-directa")),
        )
        assertEquals(listOf("age-sepe-sede-directa"), repository.portals(restricted).map { it.portalId.value })
        assertTrue(repository.portals(restricted.copy(favoritePortalIds = setOf(PortalId("dgt-sede")))).isEmpty())
    }

    private fun row(id: String, name: String, vararg fields: String) =
        CatalogSearchIndex.Row(id, 0, name, listOf(name) + fields, id)

    private companion object {
        val examples = mapOf(
            "age-sepe-sede-directa" to listOf(
                "paro", "prestación", "prestaciones", "desempleo", "subsidio", "inem",
                "atur", "prestació d'atur", "langabezia", "langabezia-prestazioa", "desemprego",
                "subsidio de desemprego",
            ),
            "tgss-importass" to listOf("vida laboral", "cotización", "cotizaciones", "importass"),
            "age-mi-carpeta-ciudadana" to listOf(
                "carpeta ciudadana", "expedientes", "notificaciones",
                "notificacions", "jakinarazpenak", "expedients", "espedienteak",
            ),
            "age-muface-sede" to listOf("talonari de receptes"),
            "aeat-sede" to listOf("dades censals", "datos censuais", "zentsu-datuak"),
            "age-direccion-general-del-catastro" to listOf(
                "cadastre", "katastroa", "discrepàncies cadastrals", "discrepancias catastrais",
            ),
        )

        val removed = mapOf(
            "dgt-sede" to listOf("puntos", "multas", "multa", "carnet", "carné", "tráfico", "permiso de conducir"),
            "seguridad-social-sede" to listOf("pensiones", "pensión", "jubilación", "tuss", "tu seguridad social"),
            "aeat-sede" to listOf("renta", "irpf", "hacienda", "iva", "agencia tributaria", "cita previa"),
            "age-fabrica-nacional-de-moneda-y-timbre-real-casa-de-la-moneda-fnmt-rcm" to
                listOf("certificado digital", "certificado fnmt", "fnmt", "ceres"),
            "age-mi-carpeta-ciudadana" to listOf("dehú"),
            "madrid-sede" to listOf("padrón", "empadronamiento", "ibi"),
            "sevilla-sede" to listOf("padrón", "empadronamiento", "ibi"),
            "age-sepe-sede-directa" to listOf("cita previa"),
            "tenerife-sede-electronica" to listOf("becas", "beca"),
            "junta-andalucia-sede" to listOf("becas junta", "becas andalucía"),
        )
    }
}
