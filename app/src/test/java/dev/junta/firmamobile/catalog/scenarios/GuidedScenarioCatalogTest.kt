package dev.junta.firmamobile.catalog.scenarios

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidedScenarioCatalogTest {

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
            val host = uri.host?.lowercase()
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
                assertEquals("Hint '$hint' must be lowercase", hint.lowercase(), hint)
                assertTrue(
                    "Hint '$hint' for ${scenario.id.value} must be an official Spanish domain",
                    officialSpanishSuffixes.any { suffix -> hint.endsWith(suffix) },
                )
            }
        }
    }

    @Test
    fun allScenariosHaveNonEmptyTrilingualTitlesSummariesAndThreeToFourSteps() {
        GuidedScenarioCatalog.all.forEach { scenario ->
            assertTrue(
                "Scenario ${scenario.id.value} must have 3..4 steps",
                scenario.steps.size in GuidedScenario.MIN_STEPS..GuidedScenario.MAX_STEPS,
            )

            ScenarioLocale.entries.forEach { locale ->
                assertTrue(
                    "Title blank for ${scenario.id.value} in $locale",
                    scenario.titleFor(locale).isNotBlank(),
                )
                assertTrue(
                    "Summary blank for ${scenario.id.value} in $locale",
                    scenario.summaryFor(locale).isNotBlank(),
                )
                assertTrue(
                    "Category label blank for ${scenario.category} in $locale",
                    scenario.category.labelFor(locale).isNotBlank(),
                )
            }

            scenario.steps.forEachIndexed { index, step ->
                assertEquals(index + 1, step.stepNumber)
                ScenarioLocale.entries.forEach { locale ->
                    assertTrue(
                        "Step ${step.stepNumber} blank for ${scenario.id.value} in $locale",
                        step.instructionFor(locale).isNotBlank(),
                    )
                }
                val buttonLabel = step.originalButtonLabel
                assertNotNull(
                    "Step ${step.stepNumber} in ${scenario.id.value} should provide a Spanish button label",
                    buttonLabel,
                )
                assertTrue(buttonLabel!!.isNotBlank())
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
    fun searchAndCategoryFiltersWorkAcrossEsEnRuLocales() {
        val esResults = GuidedScenarioCatalog.search("vida laboral", ScenarioLocale.ES)
        assertEquals(listOf("tgss-vida-laboral"), esResults.map { it.id.value })

        val enResults = GuidedScenarioCatalog.search("driving points", ScenarioLocale.EN)
        assertEquals(listOf("dgt-puntos-multas"), enResults.map { it.id.value })

        val ruResults = GuidedScenarioCatalog.search("продление сертификата", ScenarioLocale.RU)
        assertEquals(listOf("fnmt-renovacion-certificado"), ruResults.map { it.id.value })

        // Diacritic-insensitive search
        val diacriticResults = GuidedScenarioCatalog.search("declaracion renta", ScenarioLocale.ES)
        assertEquals(listOf("aeat-renta-expedientes"), diacriticResults.map { it.id.value })

        // Category scoping
        val taxOnly = GuidedScenarioCatalog.filterByCategory(GuidedScenarioCategory.TAX_AGENCY)
        assertEquals(2, taxOnly.size)
        assertTrue(taxOnly.all { it.category == GuidedScenarioCategory.TAX_AGENCY })

        val scopedSearch = GuidedScenarioCatalog.search(
            query = "certificado",
            locale = ScenarioLocale.ES,
            category = GuidedScenarioCategory.CERTIFICATES,
        )
        assertEquals(listOf("fnmt-renovacion-certificado"), scopedSearch.map { it.id.value })
    }

    @Test
    fun localeResolutionAndIdLookupHandleEdgeCases() {
        assertEquals(ScenarioLocale.ES, ScenarioLocale.fromLanguageTag("es-ES"))
        assertEquals(ScenarioLocale.EN, ScenarioLocale.fromLanguageTag("en_US"))
        assertEquals(ScenarioLocale.RU, ScenarioLocale.fromLanguageTag("ru-RU"))
        assertEquals(ScenarioLocale.ES, ScenarioLocale.fromLanguageTag("fr-FR"))
        assertEquals(ScenarioLocale.ES, ScenarioLocale.fromLanguageTag(null))

        assertNotNull(GuidedScenarioCatalog.findById("extranjeria-mercurio"))
        assertNull(GuidedScenarioCatalog.findById("non-existent-scenario"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun scenarioModelRejectsNonHttpsOfficialUrl() {
        GuidedScenario(
            id = GuidedScenarioId("invalid-http-scenario"),
            category = GuidedScenarioCategory.TRAFFIC,
            authority = "DGT",
            officialUrl = URI("http://sede.dgt.gob.es/"),
            domainHints = setOf("sede.dgt.gob.es"),
            requiresCertificate = true,
            title = LocalizedScenarioText("Título", "Title", "Заголовок"),
            summary = LocalizedScenarioText("Resumen", "Summary", "Описание"),
            steps = List(3) { idx ->
                GuidedScenarioStep(
                    stepNumber = idx + 1,
                    instruction = LocalizedScenarioText("Paso", "Step", "Шаг"),
                )
            },
        )
    }
}
