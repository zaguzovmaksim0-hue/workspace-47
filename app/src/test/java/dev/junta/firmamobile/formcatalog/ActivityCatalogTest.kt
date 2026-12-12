package dev.junta.firmamobile.formcatalog

import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityCatalogTest {
    private val cnae = ActivityBook.CNAE_2009
    private val business = ActivityBook.IAE_BUSINESS
    private val professional = ActivityBook.IAE_PROFESSIONAL
    private val artistic = ActivityBook.IAE_ARTISTIC

    @Test
    fun allPublishedClassesAndActiveGroupsAreIndexedWithoutDuplicates() {
        val counts = mapOf(cnae to 629, business to 1141, professional to 122, artistic to 32)
        assertEquals(ActivityBook.entries.toSet(), counts.keys)
        for ((book, count) in counts) {
            val items = ActivityCatalog.entries(book)
            assertEquals(count, items.size)
            assertEquals(count, items.distinctBy { it.code }.size)
            for (item in items) {
                assertEquals(book, item.book)
                assertTrue(item.label.isNotBlank())
                assertEquals(item, ActivityCatalog.search(item.code, book).single())
                assertEquals(item, ActivityCatalog.search(item.code.replace(".", ""), book).single())
            }
        }
        val rows = ActivityCatalog.entries(business)
        assertEquals(298, rows.count { it.level == ActivityLevel.GROUP })
        assertEquals(234, rows.count { it.level == ActivityLevel.INFORMATIONAL_HEADING })
        for (heading in rows.filter { it.level != ActivityLevel.GROUP }) {
            val parent = ActivityCatalog.search(heading.code.substringBefore('.'), business).single()
            assertEquals(parent.label, heading.parentLabel)
        }
    }

    @Test
    fun sameDigitsDoNotSilentlyChooseOneSystemOrOneSection() {
        assertEquals(listOf("22.11", "221.1"), ActivityCatalog.search("2211").map { it.code })
        assertEquals(cnae, ActivityCatalog.search("22.11").single().book)
        val iron = ActivityCatalog.search("221.1").single()
        assertEquals(business, iron.book)
        assertEquals("Siderurgia integral", iron.parentLabel)
        assertEquals(ActivityLevel.INFORMATIONAL_HEADING, iron.level)
        assertTrue(ActivityCatalog.search("221.1", cnae).isEmpty())
        assertTrue(ActivityCatalog.search("22.11", business).isEmpty())
        val sections = ActivityCatalog.search("IAE 011")
        assertEquals(listOf(business, professional, artistic), sections.map { it.book })
        assertEquals("Explotación extensiva de ganado bovino", sections[0].label)
        assertEquals("Doctores y Licenciados en Ciencias Biológicas", sections[1].label)
        assertEquals("Directores de cine y teatro", sections[2].label)
    }

    @Test
    fun editionAndSuppressedEntriesAreNotGuessed() {
        val programming = ActivityCatalog.search("CNAE-2009: 6201").single()
        assertEquals(ActivityLevel.CLASS, programming.level)
        assertEquals("Actividades de programación informática", programming.label)
        assertTrue(ActivityCatalog.search("CNAE-2025 62.01").isEmpty())
        assertTrue(ActivityCatalog.search("62.10", cnae).isEmpty())
        assertTrue(ActivityCatalog.search("IAE 62.01", cnae).isEmpty())
        assertTrue(ActivityCatalog.search("913", business).isEmpty())
        assertTrue(ActivityCatalog.search("745", professional).isEmpty())
        assertEquals("99.00", ActivityCatalog.search("extraterritoriales", cnae).single().code)
    }

    @Test
    fun matchingUsesEveryTermAndTheParentButPrefersTheLabelItself() {
        assertEquals("01.14", ActivityCatalog.search("  AzU\u0301car,  CAÑA  ", cnae).single().code)
        assertEquals("763", ActivityCatalog.search("programadores Informatica", professional).single().code)
        val construction = ActivityCatalog.search("IAE: conservacion, edificac completa")
        // 501.2 is also under the parent Edificación y obra civil. Prefer the direct title of 501.1.
        assertEquals(listOf("501.1", "501.2"), construction.map { it.code })
        assertEquals("501.1", ActivityCatalog.search("IAE: conservacion, edificaciones completa").single().code)
        assertEquals("221.1", ActivityCatalog.search("cabecera siderurgia", business).single().code)
        assertEquals("221", ActivityCatalog.search("siderurgia integral", business).first().code)
        assertEquals("972.1", ActivityCatalog.search("peluqueria CABALLERO", business).single().code)
        assertEquals("96.02", ActivityCatalog.search("peluquería", cnae).first().code)
        assertTrue(ActivityCatalog.search("siderurgia peluqueria").isEmpty())
    }

    @Test
    fun noticesKeepEditionScopeAndTheInformativeBreakdownsVisibleToCallers() {
        assertTrue(cnae.source.contains("CNAE-2009"))
        assertTrue(cnae.source.contains("15/01/2025"))
        for (book in listOf(business, professional, artistic)) {
            assertTrue(book.source.contains("21/03/2026"))
            assertTrue(book.source.contains("BOE-A-1990-23930"))
        }
        assertEquals("Guías de montaña", ActivityCatalog.search("889", professional).single().label)
        assertEquals(ActivityLevel.GROUP, ActivityCatalog.search("721", business).single().level)
        val services = ActivityCatalog.search("721.1", business).single()
        assertEquals("Transporte urbano colectivo", services.label)
        assertEquals(ActivityLevel.HEADING, services.level)
        assertTrue(services.book.source.contains("meramente informativo"))
    }

    @Test
    fun emptyMalformedOrExcessiveInputDoesNotDumpTheCatalog() {
        for (bad in listOf("", "   ", "!!!", "de los", "CNAE-2009:", "62 01", "62..01",
            "006201", "6201x", "６２０１", "62,01", "6201\n221", "a".repeat(200))) {
            assertTrue(bad, ActivityCatalog.search(bad).isEmpty())
        }
        assertTrue(ActivityCatalog.search("venta", limit = 0).isEmpty())
        assertTrue(ActivityCatalog.search("venta", limit = -1).isEmpty())
        val before = ActivityCatalog.search("comercio", limit = 90)
        assertEquals(90, before.size)
        assertEquals(before.take(7), ActivityCatalog.search("COMERCIO", limit = 7))
        val snapshot = ActivityCatalog.entries(cnae)
        if (snapshot is MutableList) snapshot.clear()
        assertEquals(629, ActivityCatalog.entries(cnae).size)
    }

    @Test
    fun seededCaseAccentAndSeparatorMutationsPreserveOrderingAndScope() {
        val random = Random(0x23ae)
        val accent = Regex("\\p{M}+")
        val terms = listOf("enseñanza", "programación", "informática", "alimentación", "fabricación",
            "cultivo de caña", "reparación de vehículos", "actividades de construcción", "peluquería")
        repeat(1200) {
            val original = terms.random(random)
            val book = ActivityBook.entries.random(random)
            val canonical = Normalizer.normalize(original.uppercase(Locale.ROOT), Normalizer.Form.NFD)
            val varied = accent.replace(canonical, "").replace(" ", listOf(" ... ", "\t", ", ", "/").random(random))
            val limit = random.nextInt(1, 100)
            val expected = ActivityCatalog.search(original, book, limit)
            assertEquals(original, expected, ActivityCatalog.search(varied, book, limit))
            assertTrue(expected.size <= limit && expected.all { it.book == book })
            assertEquals(expected.size, expected.distinctBy { it.code }.size)
        }
    }
}
