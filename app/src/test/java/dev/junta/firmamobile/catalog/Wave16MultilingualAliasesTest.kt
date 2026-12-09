package dev.junta.firmamobile.catalog

import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave16MultilingualAliasesTest {
    private val expected = mapOf(
        "age-sepe-sede-directa" to listOf(
            "atur", "prestació d'atur", "langabezia", "langabezia-prestazioa",
            "desemprego", "subsidio de desemprego",
        ),
        "age-mi-carpeta-ciudadana" to listOf("notificacions", "jakinarazpenak", "expedients", "espedienteak"),
        "age-muface-sede" to listOf("talonari de receptes"),
        "aeat-sede" to listOf("dades censals", "datos censuais", "zentsu-datuak"),
        "age-direccion-general-del-catastro" to listOf(
            "cadastre", "katastroa", "discrepàncies cadastrals", "discrepancias catastrais",
        ),
    )
    private val index = CatalogSearchIndex(
        (expected.keys + "unrelated").map { id ->
            CatalogSearchIndex.Row(id, 0, "Portal", listOf("Portal"), id)
        },
    )

    @Test fun allAliasesResolveOnlyToTheirExactIdWithKeyboardVariants() {
        assertEquals(18, expected.values.sumOf { it.size })
        for ((id, phrases) in expected) {
            for (phrase in phrases) {
                val variants = listOf(
                    phrase,
                    phrase.uppercase(Locale.ROOT),
                    Normalizer.normalize(phrase, Normalizer.Form.NFD),
                    normalizeCatalogSearch(phrase),
                    phrase.replace('\'', '’'),
                    phrase.replace(" ", " \t "),
                )
                for (variant in variants) {
                    assertEquals(variant, listOf(id), index.find(variant, null))
                    assertTrue(variant, index.find("$variant unrelated", null).isEmpty())
                    assertTrue(variant, index.find(variant, null) { it != id }.isEmpty())
                }
            }
        }
    }

    @Test fun unrelatedQueriesHaveNoSyntheticMatch() {
        for (query in listOf("renta", "iva", "dehú", "recetas", "certificado catastral", "padrón", "naturaleza")) {
            assertTrue(query, index.find(query, null).isEmpty())
        }
    }
}
