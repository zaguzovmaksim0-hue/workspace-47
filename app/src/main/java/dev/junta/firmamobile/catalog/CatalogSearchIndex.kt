package dev.junta.firmamobile.catalog

import java.text.Collator
import java.text.Normalizer
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Immutable public presentation index. It never grants navigation/signing
 * authority and never caches a user's query string or browsing addresses. */
internal class CatalogSearchIndex<T>(
    rows: List<Row<T>>,
    private val normalize: (String) -> String = ::normalizeCatalogSearch,
    compareNames: Comparator<String> = spanishNameComparator(),
) {
    class Row<T>(val id: String, val region: Int, val name: String, val fields: List<String>, val value: T)
    private class Indexed<T>(
        val id: String, val region: Int, val name: String, val fields: List<String>, val value: T,
    ) {
        // Use bundled hosts, not alias literals. Shared/delegated hosts remain separate cards.
        val hosts = (value as? PortalCatalogItem)?.let {
            listOfNotNull(it.entryUrl.host, it.destinationUrl.host).map { host -> host.lowercase(Locale.ROOT) }
        }.orEmpty()

        fun matches(tokens: List<String>) = tokens.all { token -> fields.any { token in it } }
    }

    private val alphabetical = rows.map { row ->
        Indexed(row.id, row.region, row.name, row.fields.map(normalize), row.value)
    }.also { require(it.map { row -> row.id }.toSet().size == it.size) }
        .sortedWith { left, right ->
            val name = compareNames.compare(left.name, right.name)
            if (name != 0) name else left.id.compareTo(right.id)
        }
    private val groups = alphabetical.groupBy { it.region }
    private val regions = groups.keys.sorted()
    // Only a bounded set of public catalog region IDs can be retained here.
    private val orders = ConcurrentHashMap<Int, List<Indexed<T>>>()

    fun find(search: String, selectedRegion: Int?, accepts: (T) -> Boolean = { true }): List<T> {
        val tokens = normalize(search).split(catalogSearchWhitespace).filter(String::isNotEmpty)
        val ordered = orderedRows(selectedRegion)
        val intents = CatalogTaskAliases.candidates(tokens)
        val host = search.takeIf { '.' in it }?.trim()?.removeSuffix(".")?.lowercase(Locale.ROOT)
        if (intents.isEmpty() && host == null) {
            return ordered.filter { accepts(it.value) && it.matches(tokens) }.map { it.value }
        }
        val key = tokens.joinToString(" ")
        val exact = mutableListOf<T>()
        val tasks = mutableListOf<T>()
        val other = mutableListOf<T>()
        for (row in ordered) {
            if (!accepts(row.value)) continue
            when {
                host in row.hosts || key in row.fields -> exact.add(row.value)
                intents.any { it.matches(row.id, tokens, row.fields) } -> tasks.add(row.value)
                row.matches(tokens) -> other.add(row.value)
            }
        }
        // Stable within each tier; each row goes to at most one tier.
        return exact.apply { addAll(tasks); addAll(other) }
    }

    private fun orderedRows(selectedRegion: Int?): List<Indexed<T>> {
        val selected = selectedRegion?.takeIf { it != 0 && it in groups } ?: 0
        return orders.getOrPut(selected) {
            val regionOrder = if (selected == 0) regions else listOf(selected) + regions.filterNot { it == selected }
            Collections.unmodifiableList(regionOrder.flatMap { groups.getValue(it) })
        }
    }

    companion object {
        private fun spanishNameComparator(): Comparator<String> {
            val collator = Collator.getInstance(Locale.forLanguageTag("es-ES")).apply { strength = Collator.PRIMARY }
            // Used only during construction; never shared by concurrent lookups.
            return Comparator(collator::compare)
        }
    }
}

/**
 * Citizen vocabulary, not authority. Search all five languages regardless of device locale: the
 * same citizen may type an official local name and English or Spanish terms in the same query.
 * Keys are bundled portal IDs, never hostnames (many different procedures share a host).
 */
private val youthCardTerms = listOf(
    "carné joven tarjeta joven", "carnet jove targeta jove", "youth card",
    "gazte txartela gazte-txartela", "carné xove tarxeta xuvenil",
)
private val citizenTerms = mapOf(
    "junta-andalucia-carne-joven" to youthCardTerms,
    "comunidad-madrid-cuenta-digital-carne-joven" to youthCardTerms,
    "aeat-sede" to listOf(
        "renta IRPF cita previa", "renda cita prèvia", "income tax appointment",
        "errenta aitorpena aurretiko hitzordua", "renda cita previa",
    ),
    "tgss-importass" to listOf(
        "informe de vida laboral cotizaciones", "informe de vida laboral cotitzacions",
        "work history contribution record", "lan bizitza lan-bizitza kotizazioak", "vida laboral cotizacións",
    ),
    "age-instituto-de-mayores-y-servicios-sociales-imserso" to listOf(
        "pensiones no contributivas", "pensions no contributives", "non-contributory pensions",
        "kotizazio gabeko pentsioak", "pensións non contributivas",
    ),
    // Tenerife's scholarship office directs applicants to this electronic office, not to the REG alias:
    // https://www.tenerife.es/es/becas-y-ayudas-al-estudio
    "tenerife-sede-electronica" to listOf(
        "becas ayudas al estudio", "beques ajuts a l'estudi", "scholarships student grants",
        "bekak ikasketetarako laguntzak", "bolsas de estudo axudas ao estudo",
    ),
    "age-centro-para-el-desarrollo-tecnologico-industrial-cdti" to listOf(
        "validar certificado digital", "validar certificat digital", "check digital certificate",
        "ziurtagiri digitala egiaztatu", "comprobar certificado dixital",
    ),
)

internal fun catalogSearchAliases(portalId: PortalId): List<String> = citizenTerms[portalId.value].orEmpty()

private val catalogSearchWhitespace = Regex("[\\s\\p{Z}]+")
private val catalogCombiningMarks = Regex("\\p{M}+")
internal fun normalizeCatalogSearch(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
    .replace(catalogCombiningMarks, "")
    .lowercase(Locale.ROOT)
    .replace("l·l", "ll")
    .replace("ŀl", "ll")
    .replace('’', '\'')
    .trim()
