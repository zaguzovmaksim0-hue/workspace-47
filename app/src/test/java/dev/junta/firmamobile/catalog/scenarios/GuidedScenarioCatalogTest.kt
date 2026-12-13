package dev.junta.firmamobile.catalog.scenarios

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import java.net.URI
import java.util.Locale
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
class GuidedScenarioCatalogTest {
    private fun translated(tag: String) = ApplicationProvider.getApplicationContext<Context>()
        .createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) }).resources


    private val officialSpanishSuffixes = setOf(
        ".gob.es",
        ".redsara.es",
        ".seg-social.es",
        ".fnmt.es",
        ".060.es",
    )

    @Test
    fun catalogContainsAllEightExpectedSpanishProceduresWithUniqueIds() {
        val expectedIds = setOf(
            "tgss-vida-laboral",
            "aeat-estar-al-corriente",
            "aeat-renta-expedientes",
            "age-carpeta-ciudadana",
            "dehu-notificaciones",
            "extranjeria-mercurio",
            "dgt-puntos-multas",
            "fnmt-renovacion-certificado",
        )

        assertEquals(8, GuidedScenarioCatalog.all.size)
        assertEquals(expectedIds, GuidedScenarioCatalog.all.map { it.id.value }.toSet())
    }

    @Test
    fun allOfficialUrlsUseHttpsAndOfficialSpanishDomains() {
        GuidedScenarioCatalog.all.forEach { scenario ->
            val uri = scenario.officialUrl
            assertEquals("Scenario ${scenario.id.value} must use https", "https", uri.scheme)
            val host = uri.host?.lowercase(Locale.ROOT)
            assertNotNull("Scenario ${scenario.id.value} must have a host", host)
            assertTrue(
                "Host '$host' for ${scenario.id.value} must be an official Spanish domain",
                officialSpanishSuffixes.any { suffix -> host!!.endsWith(suffix) },
            )
            assertTrue(
                "Scenario ${scenario.id.value} official host '$host' must match its own domainHints",
                GuidedScenarioCatalog.findByUrl(uri.toString()).any { it.id == scenario.id },
            )
        }
    }

    @Test
    fun allDomainHintsAreValidOfficialSpanishHosts() {
        GuidedScenarioCatalog.all.forEach { scenario ->
            assertTrue("domainHints must not be empty for ${scenario.id.value}", scenario.domainHints.isNotEmpty())
            scenario.domainHints.forEach { hint ->
                assertFalse("Hint '$hint' must not contain scheme", "://" in hint)
                assertEquals("Hint '$hint' must be lowercase", hint.lowercase(Locale.ROOT), hint)
                assertTrue(
                    "Hint '$hint' for ${scenario.id.value} must be an official Spanish domain",
                    officialSpanishSuffixes.any { suffix -> hint.endsWith(suffix) },
                )
            }
        }
    }

    @Test
    fun allStepsHaveTextAndQuotedControlsInEveryLocale() {
        for (tag in listOf("es", "en", "ca", "gl", "eu")) {
            val resources = translated(tag)
            GuidedScenarioCatalog.all.forEach { scenario ->
                assertTrue(resources.getString(scenario.title).isNotBlank())
                assertTrue(resources.getString(scenario.summary).isNotBlank())
                assertTrue(scenario.steps.size in GuidedScenario.MIN_STEPS..GuidedScenario.MAX_STEPS)
                for (step in scenario.steps) {
                    val text = resources.getString(step)
                    assertTrue("Missing original control in $tag", '«' in text && '»' in text)
                }
            }
        }
    }

    @Test
    fun hostMatchingRecognizesOfficialHostsAndSubdomainsAndRejectsLookalikes() {
        val dehuMatches = GuidedScenarioCatalog.findByHost("dehu.redsara.es")
        assertEquals(listOf("dehu-notificaciones"), dehuMatches.map { it.id.value })

        val carpetaAliasMatches = GuidedScenarioCatalog.findByHost("carpeta.gob.es")
        assertEquals(listOf("age-carpeta-ciudadana"), carpetaAliasMatches.map { it.id.value })

        val subdomainMatches = GuidedScenarioCatalog.findByHost("app.sede.dgt.gob.es")
        assertEquals(listOf("dgt-puntos-multas"), subdomainMatches.map { it.id.value })

        val fnmtMatches = GuidedScenarioCatalog.findByHost("sede.fnmt.gob.es")
        assertEquals(listOf("fnmt-renovacion-certificado"), fnmtMatches.map { it.id.value })

        // Spoofed/lookalike domains and non-HTTPS URLs must not match
        assertTrue(GuidedScenarioCatalog.findByHost("evil-sede.dgt.gob.es").isEmpty())
        assertTrue(GuidedScenarioCatalog.findByHost("sede.dgt.gob.es.attacker.com").isEmpty())
        assertTrue(GuidedScenarioCatalog.findByHost("http://dehu.redsara.es/").isEmpty())
        assertTrue(GuidedScenarioCatalog.findByHost("").isEmpty())
        assertTrue(GuidedScenarioCatalog.findByUrl("http://dehu.redsara.es/").isEmpty())
    }

    @Test
    fun urlBestMatchDistinguishesMultipleAeatProceduresByPath() {
        val g304Match = GuidedScenarioCatalog.findBestMatchForUrl(
            "https://sede.agenciatributaria.gob.es/Sede/procedimientoini/G304.shtml?lang=es",
        )
        assertEquals("aeat-estar-al-corriente", g304Match?.id?.value)

        val rentaMatch = GuidedScenarioCatalog.findBestMatchForUrl(
            "https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html",
        )
        assertEquals("aeat-renta-expedientes", rentaMatch?.id?.value)

        val aeatMatches = GuidedScenarioCatalog.findByUrl("https://sede.agenciatributaria.gob.es/")
        assertEquals(
            setOf("aeat-estar-al-corriente", "aeat-renta-expedientes"),
            aeatMatches.map { it.id.value }.toSet(),
        )
    }

    @Test
    fun categoryAndSearchRespectLocalizedResourcesAndSpanishFallback() {
        val queries = mapOf(
            "es" to "vida laboral", "en" to "employment history",
            "ca" to "vida laboral", "gl" to "vida laboral", "eu" to "lan-bizitza", "ru-RU" to "vida laboral",
        )
        queries.forEach { (tag, search) ->
            val found = GuidedScenarioCatalog.search(search, translated(tag))
            assertEquals("tgss-vida-laboral", found.single().id.value)
        }
        val tax = GuidedScenarioCategory.TAX_AGENCY
        assertEquals(2, GuidedScenarioCatalog.filterByCategory(tax).size)
        assertEquals(
            "aeat-renta-expedientes",
            GuidedScenarioCatalog.search("declaracion renta", translated("es"), tax).single().id.value,
        )
        val driving = GuidedScenarioCatalog.search("driving points", translated("en"))
        assertEquals("dgt-puntos-multas", driving.single().id.value)
        assertNotNull(GuidedScenarioCatalog.findById("extranjeria-mercurio"))
        assertNull(GuidedScenarioCatalog.findById("missing"))
    }

    @Test
    fun forgedAuthoritiesNeverOfferGuidance() {
        val random = kotlin.random.Random(726)
        repeat(100) {
            val official = GuidedScenarioCatalog.all.random(random).officialUrl.host
            listOf("$official.bad.example", "bad.example@$official", "$official:8080").forEach { forged ->
                assertNull(GuidedScenarioCatalog.findBestMatchForUrl("https://$forged/"))
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun scenarioModelRejectsNonHttpsOfficialUrl() {
        GuidedScenarioCatalog.all.first().copy(officialUrl = URI("http://sede.dgt.gob.es/"))
    }
}
