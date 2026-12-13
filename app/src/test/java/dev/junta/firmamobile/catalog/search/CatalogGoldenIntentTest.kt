package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import java.util.Locale
import kotlin.random.Random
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
class CatalogGoldenIntentTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources
    private val bundle = loadBundledPublicPortalCatalog()
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, bundle,
    )
    private val index = checkNotNull(repository.intentIndex(resources))
    private val locales = listOf("es", "ca", "eu", "gl", "en").map(Locale::forLanguageTag)

    @Test fun fragmentsExplainExistingHitsWithoutAlteringAccessibleDestinations() {
        val locale = Locale.forLanguageTag("es")
        val matched = index.find("vida", null)
        val card = matched.cards.single { it.portalId.value == "tgss-importass" }
        assertEquals(repository.searchIndex.find("vida", null), matched.cards)
        val reason = matched.reasons.getValue(card.portalId)
        assertEquals("Tema: vida laboral", reason.text(locale))
        assertEquals("Topic: work history", reason.text(Locale.ENGLISH))
        val labels = index.suggestions.completions("VÍDA", locale)
        assertEquals("vida laboral", labels.first())
        assertTrue("informe de vida laboral" in labels)
        for (lang in locales) {
            val popular = index.suggestions.completions("", lang)
            assertEquals(5, popular.distinct().size)
            assertTrue(popular.first() in reason.text(lang))
            for (phrase in popular) {
                assertTrue(phrase, index.find(phrase, null).cards.isNotEmpty())
            }
            for (invalid in listOf("vida.example", "https://vida", "vida@x", "vida?".repeat(80), "303", "vida/")) {
                assertTrue(invalid, index.suggestions.completions(invalid, lang).isEmpty())
            }
        }
        assertTrue(index.find("vida.example", null).reasons.isEmpty())
    }

    @Test fun fiveLanguageCitizenJourneysRankTheIntendedCardFirst() {
        val cards = repository.portals().associateBy { it.portalId.value }
        val failures = mutableListOf<String>()
        var cases = 0
        for ((id, variants) in examples) {
            val queries = variants.split('|')
            assertEquals(locales.size, queries.size)
            for (query in queries) {
                val results = index.find(query, null)
                val first = results.cards.firstOrNull()
                if (first?.portalId?.value != id) failures += query + " -> " + first?.portalId
                results.cards.forEach { assertSame(cards.getValue(it.portalId.value), it) }
                assertEquals(query, results.cards.distinctBy { it.portalId }, results.cards)
                cases++
            }
        }
        assertTrue("golden cases: " + cases, cases >= 150)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun allRelatedOrganisationsExplainThatTheCardIsNotAForm() {
        for (query in listOf("modelo 303", "060", "residence permit", "padrón Madrid", "traffic fines", "NIE")) {
            val result = index.find(query, null)
            val first = result.cards.first()
            val note = result.reasons.getValue(first.portalId)
            assertTrue(query, note.related)
            for (locale in locales) {
                val text = note.text(locale)
                assertTrue(text, text.isNotBlank() && '{' !in text && "http" !in text && "QA" !in text)
            }
            assertTrue(note.text(Locale.ENGLISH).contains("does not open"))
            assertEquals(note.text(Locale.forLanguageTag("es")), note.text(Locale.JAPANESE))
        }
    }

    @Test fun everyPublishedCodeMapsToThisCatalogAndNoNearbyNumberIsInvented() {
        val codes = mapOf(
            "2240787" to "age-administrador-de-infraestructuras-ferroviarias-adif",
            "3057517" to "age-secretaria-de-estado-de-comercio",
            "15602" to "gva-sede",
            "385" to "murcia-sede",
            "1017701" to "euskadi-sede-electronica",
            "24697" to "la-rioja-oficina-electronica",
            "1786719" to "diputacion-avila-portal",
            "2057" to "diputacion-barcelona-portal",
            "341" to "diputacion-caceres-portal",
            "761" to "diputacion-cadiz-portal",
            "1881117" to "diputacion-castellon-portal",
            "8876" to "diputacion-cordoba-portal",
            "X004" to "diputacion-a-coruna-portal",
            "2092234" to "diputacion-guadalajara-sede",
            "50709505" to "diputacion-pontevedra-sede",
            "12183" to "diputacion-salamanca-sede",
            "53F1" to "comunidad-madrid-cuenta-digital-carne-joven",
            "46" to "educacion-convocatoria-46",
            "PR004A" to "galicia-sede",
        )
        val random = Random(303_060)
        val known = codes.keys + setOf("060", "303")
        for ((code, id) in codes) {
            val entry = bundle.entries.single { it.portalId.value == id }
            assertTrue(code, code in CatalogWords.tokens(entry.displayName + " " + entry.purpose).map { it.uppercase() })
            val result = index.find(code, null)
            assertEquals(code, id, result.cards.first().portalId.value)
            assertTrue(code, !result.reasons.getValue(entry.portalId).related)
            repeat(16) {
                val at = code.indices.random(random)
                val different = code.replaceRange(at, at + 1, random.nextInt(10).toString())
                if (different !in known) {
                    assertTrue(different, index.find("trámite " + different, null).cards.isEmpty())
                }
            }
        }
        for (typo in listOf("modelo 033", "modelo 3030", "modelo 30", "06O", "06", "0060", "PR004B", "53F", "9999")) {
            assertTrue(typo, index.find(typo, null).cards.isEmpty())
        }
    }

    @Test fun exactCardsHostsAndCityQualifiersCannotBeReplacedBySuggestions() {
        for (entry in bundle.entries) {
            assertEquals(entry.portalId, index.find(entry.portalId.value, null).cards.first().portalId)
        }
        for (address in listOf("https://dgt.invalid/?q=303", "séde.dgt.gob.es", "sede.dgt.gob.es.example")) {
            assertTrue(address, index.find(address, null).cards.isEmpty())
        }
        assertEquals(listOf("madrid-sede"), ids("padrón Madrid"))
        assertEquals(listOf("sevilla-sede"), ids("padrón Sevilla"))
        for (query in listOf("padrón Málaga", "padrón desconocido", "paro astronomía", "modelo 303 Barcelona")) {
            assertTrue(query, ids(query).isEmpty())
        }
        assertEquals(listOf("sevilla-sede", "madrid-sede"), ids("padrón", PortalRegionCode.ANDALUSIA))
        assertEquals(listOf("madrid-sede", "sevilla-sede"), ids("padrón", PortalRegionCode.MADRID))
    }

    @Test fun corruptionOrMissingLocaleCannotPublishPartiallyBoundTaxonomy() {
        val source = resources.openRawResource(R.raw.catalog_search_taxonomy_v1).bufferedReader().use { it.readText() }
        val parser = CatalogTaxonomyReader(repository.portals())
        val topics = parser.parse(source).topics
        assertEquals(repository.portalIds, topics.values.flatten().toSet())
        for (invalid in listOf(
            source.replaceFirst("\"version\": 1", "\"version\": 1, \"version\": 1"),
            source.replaceFirst("\"version\": 1", "\"version\": 2"),
            source.replaceFirst("\"en\":", "\"zz\":"),
            source.replaceFirst("age-pag-reg", "unknown-id"),
            source.replaceFirst("\"ES-AN\"", "\"ES-ZZ\""),
            source.replaceFirst("{count}", "{topic}"),
            source.replaceFirst("{topic}", "{topic}{topic}"),
            source.replaceFirst("Impuestos y autónomos", "https://not-a-portal.invalid"),
            source.replaceFirst("Impuestos y autónomos", "\\uD800"),
            source.replaceFirst("\"municipal\"", "\"unreviewed\""),
            source + source + source,
        )) assertTrue(runCatching { parser.parse(invalid) }.isFailure)
    }

    private fun ids(query: String, region: PortalRegionCode? = null) =
        index.find(query, region?.ordinal).cards.map { it.portalId.value }

    // Independently specified phrases in es / ca / eu / gl / en order. Do not generate from aliases.
    private val examples = listOf(
        "age-sepe-sede-directa" to
            "¿Puedo cobrar el paro?|Com demanar l’atur?|Nola eskatu langabezia prestazioa?|Como cobrar o paro?|How can I claim unemployment benefits?",
        "tgss-importass" to
            "Descargar mi vida laboral|Descarregar la vida laboral|Nire lan‑bizitza deskargatu|Descargar a miña vida laboral|How to download my work history",
        "age-mi-carpeta-ciudadana" to
            "Mis notificaciones pendientes|Les meves notificacions pendents|Nire espedienteak|Os meus avisos oficiais|Check my applications",
        "age-clave-portal" to
            "¿Cómo registrarme en Cl@ve?|Registrar-me a Cl@ve|Cl@ve sisteman erregistratu|Rexistrarme en Cl@ve|How to sign up for Cl@ve",
        "aeat-sede" to
            "Mis datos censales|Les meves dades censals|Errolda datuak|Os meus datos censuais|View my tax census details",
        "age-direccion-general-del-catastro" to
            "¿Cómo corregir datos catastrales?|Discrepàncies cadastrals|Katastroko datuak zuzendu|Corrixir datos catastrais|Correct my cadastral details",
        "age-muface-sede" to
            "Talonario de recetas|Talonari de receptes|Errezeta taloitegia|Talonario de receitas|My prescription booklet",
        "age-centro-para-el-desarrollo-tecnologico-industrial-cdti" to
            "Comprobar mi certificado digital|Validar el certificat digital|Ziurtagiri digitala egiaztatu|Validar o certificado dixital|Verify my digital certificate",
        "junta-andalucia-carne-joven" to
            "Carnet joven Andalucía|Targeta jove Andalusia|Andaluzia gazte txartela|Carné xove Andalucía|Andalusia youth card",
        "comunidad-madrid-cuenta-digital-carne-joven" to
            "Tarjeta joven Madrid|Carnet jove Madrid|Madrid gazte txartela|Tarxeta xuvenil Madrid|Madrid youth card",
        "age-reg-redsara" to
            "Registro general del Estado|Registre general de l’Estat|Estatuko erregistroa|Rexistro xeral do Estado|General online registry",
        "aeat-sede" to
            "Modelo 303|Model 303|303 eredua|Modelo-303|VAT form 303",
        "age-pag-reg" to
            "Teléfono 060|Telèfon 060|060 telefonoa|Información 060|060 helpline",
        "tgss-importass" to
            "Dar de alta como autónomo|Quota d’autònoms|Autonomoen kuota|Cota de autónomos|How to register as self-employed",
        "dgt-sede" to
            "Mis puntos del carnet|Permís de conduir|Trafiko isunak|Puntos do carné|Renew my driving licence",
        "age-ministerio-de-inclusion-seguridad-social-y-migraciones" to
            "¿Cómo renovar residencia?|Permís de residència|Bizileku baimena|Expediente de estranxeiría|Renew my residence permit",
        "age-cuerpo-nacional-de-policia" to
            "Cita para huellas|Presa d’empremtes|TIE berritu|Toma de pegadas|Fingerprinting appointment",
        "madrid-sede" to
            "Padrón de Madrid|Certificat d’empadronament Madrid|Madrid udal errolda|Padrón municipal Madrid|Proof of address Madrid",
        "sevilla-sede" to
            "Ayuntamiento de Sevilla|Ajuntament de Sevilla|Sevilla udala|Concello de Sevilla|Sevilla city hall",
        "age-ministerio-de-vivienda-y-agenda-urbana" to
            "Ayuda al alquiler|Ajuts al lloguer|Alokairurako laguntza|Axuda ao alugueiro|Rent support",
        "seguridad-social-sede" to
            "Apoderamiento por trámites|Apoderament per tràmits|Izapideetarako ahalordea|Apoderamento por trámites|Social security power of attorney",
        "age-portal-de-la-transparencia" to
            "Derecho de acceso a información|Accés a la informació pública|Gardentasun ataria|Dereito á información|Freedom of information",
        "galicia-sede" to
            "Solicitud genérica Xunta|Sol·licitud general de Galícia|Galiziako eskaera orokorra|Solicitude xeral da Xunta|Galicia general application",
        "catalunya-tramits-peticio-generica" to
            "Petición genérica gencat|Petició genèrica|Gencat eskaera|Petición xenérica gencat|General request Catalonia",
        "junta-andalucia-sede" to
            "Registro Junta Andalucía|Registre Junta Andalusia|Andaluziako aurkezpen orokorra|Presentación xeral en Andalucía|Andalusian government registry",
        "age-fondo-de-garantia-salarial-fogasa" to
            "Salarios impagados|Salaris pendents|Ordaindu gabeko soldatak|Salarios pendentes|Unpaid wages",
        "extremadura-portal-tributario" to
            "Impuestos de Extremadura|Impostos Extremadura|Extremadurako zerga ataria|Impostos de Estremadura|Extremadura taxes",
        "justicia-sede-judicial" to
            "Sede judicial|Seu judicial|Egoitza judiziala|Área privada xudicial|Court portal",
        "age-sepe-sede-directa" to
            "Subsidio de desmpleo|Prestació per desocupacció|Langabeiza prestazioa|Subsidio de desemprgeo|Unemployemnt benefits",
        "tgss-importass" to
            "Mi vida labroal|Cotitzacoins|Lan-biztiza|Informe da vida labral|My work histroy",
        "age-ministerio-de-vivienda-y-agenda-urbana" to
            "Ayuda al alqulier|Ajuts al llogeur|Etxebiztiza|Axuda ao aluguerio|Rent supprot",
    )
}
