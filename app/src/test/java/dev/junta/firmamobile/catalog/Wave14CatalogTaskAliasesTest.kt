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

        val clave = entries.getValue("age-clave-portal")
        assertEquals("https://clave.gob.es/", clave.entryUrl.toString())
        assertTrue(clave.purpose.contains("Información y registro"))
        assertEquals(null, clave.profileId)
        val sepe = entries.getValue("age-sepe-sede-directa")
        assertEquals("https://sede.sepe.gob.es/", sepe.entryUrl.toString())
        assertTrue(sepe.purpose.contains("prestación o subsidio por desempleo"))
        val importass = entries.getValue("tgss-importass")
        assertEquals(
            "https://portal.seg-social.gob.es/wps/myportal/importass/importass/personal/",
            importass.entryUrl.toString(),
        )
        assertTrue(importass.purpose.contains("Acceso al Área personal"))
        val aeat = entries.getValue("aeat-sede")
        assertEquals("https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html", aeat.entryUrl.toString())
        assertEquals("Autenticación Client TLS para el acceso de solo lectura a Mis datos censales.", aeat.purpose)
        assertEquals("aeat-mis-datos-censales", aeat.profileId?.value)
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
        assertEquals(
            listOf("exact-title", "exact-region", "age-sepe-sede-directa", "incidental"),
            index.find(" PARO ", null),
        )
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

    @Test fun fiveLocaleTasksMatchOnlyTheirBundledDestination() {
        val cards = repository.portals().associateBy { it.portalId.value }
        val targetIds = localeExamples.values.flatMap { it.keys }.toSet()
        val index = CatalogSearchIndex(
            targetIds.map { row(it, "Neutral", "compatible") } +
                row("dgt-sede", "Unrelated", "foreignqualifier"),
        )
        assertEquals(setOf("es", "en", "ca", "eu", "gl"), localeExamples.keys)
        // Galician and Catalan share this normalized token; do not duplicate the intent.
        assertEquals(listOf("age-mi-carpeta-ciudadana"), index.find("notificacións", null))
        for ((locale, destinations) in localeExamples) {
            assertEquals(targetIds, destinations.keys)
            for ((id, terms) in destinations) {
                for (term in terms) {
                    val label = "$locale / $id / $term"
                    assertSame(label, cards.getValue(id), search(term).single { it.portalId.value == id })
                    assertEquals(label, listOf(id), index.find(term, null))
                    assertEquals(label, listOf(id), index.find("$term compatible", null))
                    assertTrue(label, index.find("$term foreignqualifier", null).isEmpty())
                    assertTrue(label, search("$term zzqforeignqualifier").none { it.portalId.value == id })
                }
            }
        }
    }

    @Test fun wholeBenefitQuestionsAndWorkHistoryQueriesKeepTheExistingCardAndFilter() {
        val sepe = "age-sepe-sede-directa"
        val importass = "tgss-importass"
        val cards = repository.portals().associateBy { it.portalId.value }
        for ((destination, queries) in mapOf(
            "age-clave-portal" to listOf(
                "¿Registro en Cl@ve?", "Register for Cl@ve", "Registre a Cl@ve",
                "Cl@ve sisteman erregistratu", "Rexistro en Cl@ve",
            ),
            sepe to listOf(
                "¿Cómo pedir el paro?", "How to apply for unemployment benefits?", "Com demanar l’atur?",
                "Nola eskatu langabezia prestazioa?", "Como solicitar o paro?",
            ),
            importass to listOf(
                "«Mi vida laboral»", "My work history", "La meva vida laboral", "Nire lan‑bizitza", "A miña vida laboral",
            ),
        )) {
            for (query in queries) {
                assertSame(query, cards.getValue(destination), search(query).single { it.portalId.value == destination })
                assertTrue(query, search("$query zzunknown").none { it.portalId.value == destination })
                val restricted = PortalCatalogQuery(
                    searchText = query, filter = PortalCatalogFilter.FAVORITES,
                    favoritePortalIds = setOf(PortalId("dgt-sede")),
                )
                assertTrue(repository.portals(restricted).isEmpty())
            }
        }
    }

    @Test fun aeatCensusQueriesRankReadOnlyCardWithoutInventingCertificateProcedures() {
        val aeat = "aeat-sede"
        for (term in examples.getValue(aeat)) {
            val results = search(term).map { it.portalId.value }
            assertEquals(term, aeat, results.first())
            assertFalse(term, "dgt-sede" in results)
            assertFalse(term, "extremadura-portal-tributario" in results)
        }
        for (term in retiredAeatQueries) {
            assertFalse(term, search(term).any { it.portalId.value == aeat })
        }
        // Real metadata remains searchable even when it is not an audited task alias.
        assertTrue(search("agencia tributaria").any { it.portalId.value == aeat })
        assertTrue(search("certificado tributario").any { it.portalId.value == "extremadura-portal-tributario" })
        assertEquals("extremadura-portal-tributario", search("portal tributario").first().portalId.value)
    }

    @Test fun seededEveryAliasRejectsNonAliasFragmentsAndIncompatibleTokens() {
        val random = Random(290105)
        val known = examples.values.flatten().map { normalizeCatalogSearch(it).split(' ').toSet() }.toSet()
        // No searchable metadata here: ordinary metadata substring matching is intentionally unchanged.
        val index = CatalogSearchIndex(
            examples.keys.map { CatalogSearchIndex.Row(it, 0, "000", emptyList(), it) } +
                CatalogSearchIndex.Row("dgt-sede", 0, "000", emptyList(), "dgt-sede"),
        )
        val qualifiers = listOf("astronomy", "pasaporte", "foreignqualifier")
        for ((id, terms) in examples) {
            for (term in terms) {
                val tokens = normalizeCatalogSearch(term).split(' ')
                repeat(8) {
                    val variant = term.split(' ').joinToString(listOf(" ", "\t", "\u00a0").random(random)) {
                        val spelling = if (random.nextBoolean()) {
                            Normalizer.normalize(it, Normalizer.Form.NFD)
                        } else {
                            normalizeCatalogSearch(it)
                        }
                        if (random.nextBoolean()) spelling.uppercase(Locale.ROOT) else spelling
                    }
                    assertEquals(variant, listOf(id), index.find(variant, null))
                    assertTrue(variant, index.find("$variant ${qualifiers.random(random)}", null).isEmpty())
                    val position = tokens.indices.filter { tokens[it].length > 1 }.random(random)
                    val token = tokens[position]
                    val cut = random.nextInt(1, token.length)
                    val fragment = if (random.nextBoolean()) token.take(cut) else token.takeLast(cut)
                    val truncated = tokens.toMutableList().apply { this[position] = fragment }
                    // A truncation can be another valid alias (e.g. prestación from prestaciones).
                    if (truncated.toSet() !in known) {
                        assertTrue(truncated.toString(), index.find(truncated.joinToString(" "), null).isEmpty())
                    }
                    val embedded = tokens.toMutableList().apply { this[position] = "zz${token}zz" }
                    assertTrue(embedded.toString(), index.find(embedded.joinToString(" "), null).isEmpty())
                }
            }
        }
    }

    private fun row(id: String, name: String, vararg fields: String) =
        CatalogSearchIndex.Row(id, 0, name, listOf(name) + fields, id)

    private companion object {
        val wave14Examples = mapOf(
            "age-clave-portal" to listOf("cl@ve"),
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

        val localeExamples = mapOf(
            "es" to mapOf(
                "age-clave-portal" to listOf("registro en clave", "registro en cl@ve"),
                "age-sepe-sede-directa" to listOf(
                    "prestación por desempleo", "solicitar el paro",
                    "pedir el paro", "cómo pedir el paro",
                ),
                "tgss-importass" to listOf("informe de vida laboral", "bases de cotización", "mi vida laboral"),
                "aeat-sede" to listOf("datos censales", "mis datos censales"),
                "age-mi-carpeta-ciudadana" to listOf("notificaciones oficiales", "mis expedientes"),
            ),
            "en" to mapOf(
                "age-clave-portal" to listOf("register for clave", "register for cl@ve"),
                "age-sepe-sede-directa" to listOf(
                    "unemployment benefit", "unemployment benefits",
                    "apply for unemployment benefits", "how to apply for unemployment benefits",
                ),
                "tgss-importass" to listOf("employment history", "contribution record", "my work history"),
                "aeat-sede" to listOf("census data", "tax census"),
                "age-mi-carpeta-ciudadana" to listOf("official notifications", "my administrative files"),
            ),
            "ca" to mapOf(
                "age-clave-portal" to listOf("registre a clave", "registre a cl@ve"),
                "age-sepe-sede-directa" to listOf(
                    "prestació per desocupació", "subsidi d'atur",
                    "demanar l'atur", "com demanar l'atur",
                ),
                "tgss-importass" to listOf("cotitzacions", "bases de cotització", "la meva vida laboral"),
                "aeat-sede" to listOf("les meves dades censals", "cens tributari"),
                "age-mi-carpeta-ciudadana" to listOf("notificacions oficials", "els meus expedients"),
            ),
            "eu" to mapOf(
                "age-clave-portal" to listOf("clave sisteman erregistratu", "cl@ve sisteman erregistratu"),
                "age-sepe-sede-directa" to listOf(
                    "langabezia prestazioa", "langabezia-sorospena",
                    "langabezia prestazioa eskatu", "nola eskatu langabezia prestazioa",
                ),
                "tgss-importass" to listOf("lan-bizitza", "kotizazio-oinarriak", "nire lan-bizitza"),
                "aeat-sede" to listOf("errolda datuak", "zerga errolda"),
                "age-mi-carpeta-ciudadana" to listOf("jakinarazpen ofizialak", "nire espedienteak"),
            ),
            "gl" to mapOf(
                "age-clave-portal" to listOf("rexistro en clave", "rexistro en cl@ve"),
                "age-sepe-sede-directa" to listOf(
                    "prestación por desemprego", "subsidio por desemprego",
                    "solicitar o paro", "como solicitar o paro",
                ),
                "tgss-importass" to listOf("informe da vida laboral", "cotizacións", "a miña vida laboral"),
                "aeat-sede" to listOf("os meus datos censuais", "censo tributario"),
                "age-mi-carpeta-ciudadana" to listOf("notificacións oficiais", "os meus expedientes"),
            ),
        )

        val examples = wave14Examples.mapValues { (id, terms) ->
            terms + localeExamples.values.flatMap { it[id].orEmpty() }
        }

        val retiredAeatQueries = listOf(
            "datos fiscales", "certificado tributario", "tax data", "tax certificate",
            "dades fiscals", "certificat tributari", "zerga datuak", "zerga-ziurtagiria",
            "datos fiscais", "certificado de situación censual", "certificado de situación censal",
            "G313", "tax return", "declaración de la renta",
        )

        val removed = mapOf(
            "dgt-sede" to listOf("puntos", "multas", "multa", "carnet", "carné", "tráfico", "permiso de conducir"),
            "seguridad-social-sede" to listOf("pensiones", "pensión", "jubilación", "tuss", "tu seguridad social"),
            "aeat-sede" to
                (listOf("renta", "irpf", "hacienda", "iva", "agencia tributaria", "cita previa") + retiredAeatQueries),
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
