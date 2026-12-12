package dev.junta.firmamobile.catalog

import java.net.URI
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
    private class Indexed<T>(row: Row<T>, normalize: (String) -> String) {
        val id = row.id
        val region = row.region
        val name = row.name
        val fields = row.fields.map(normalize)
        val value = row.value
        val exactName = normalize(name).collapseSearchWhitespace()
        val exactId = normalize(id).collapseSearchWhitespace()

        // Use bundled hosts, not alias literals. Shared/delegated hosts remain separate cards.
        val hosts = (value as? PortalCatalogItem)?.let {
            listOfNotNull(it.entryUrl.host, it.destinationUrl.host)
                .map { host -> host.lowercase(Locale.ROOT).removeSuffix(".") }
        }.orEmpty()

        fun matches(tokens: List<String>) = tokens.all { token -> fields.any { token in it } }
    }

    private val alphabetical = rows.map { row ->
        Indexed(row, normalize)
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
        val ordered = orderedRows(selectedRegion)
        val raw = search.trim()
        return if (isCatalogAddressQuery(raw)) {
            matchingHost(catalogAddressHost(raw), ordered, accepts)
        } else {
            matchingText(normalize(search).collapseSearchWhitespace(), ordered, accepts)
        }
    }

    // A pasted address only selects cards with the very same bundled host.
    private fun matchingHost(host: String?, ordered: List<Indexed<T>>, accepts: (T) -> Boolean): List<T> =
        if (host == null) emptyList() else ordered.filter { host in it.hosts && accepts(it.value) }.map { it.value }

    private fun matchingText(key: String, ordered: List<Indexed<T>>, accepts: (T) -> Boolean): List<T> {
        val tokens = key.split(' ').filter(String::isNotEmpty)
        // Only the reviewed task vocabulary tolerates surrounding punctuation and
        // typographic hyphens. Host matching, raw metadata and launch targets stay exact.
        val taskKey = key.trim { it in TASK_WRAPPERS }.replace('‐', '-').replace('‑', '-')
        val taskTokens = if (taskKey == key) tokens else taskKey.split(' ').filter(String::isNotEmpty)
        val intents = CatalogTaskAliases.candidates(taskTokens)
        val exact = mutableListOf<T>()
        val tasks = mutableListOf<T>()
        val other = mutableListOf<T>()
        for (row in ordered) {
            if (!accepts(row.value)) continue
            when {
                key.isNotEmpty() && (key == row.exactName || key == row.exactId) -> exact.add(row.value)
                intents.isNotEmpty() && key in row.fields -> exact.add(row.value)
                intents.any { it.matches(row.id, taskTokens, row.fields) } -> tasks.add(row.value)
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
        private const val TASK_WRAPPERS = " ¿?¡!«»“”\""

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
    "tgss-importass" to listOf(
        "informe de vida laboral cotizaciones", "informe de vida laboral cotitzacions",
        "work history contribution record", "lan bizitza lan-bizitza kotizazioak", "vida laboral cotizacións",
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

private fun String.collapseSearchWhitespace(): String = replace(catalogSearchWhitespace, " ").trim()

private const val MAX_URL_PORT = 65535
private val bareCatalogDomain = Regex("[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+\\.?")
// Include non-ASCII letters/marks in detection, but never in the accepted DNS spelling.
private val domainLikeQuery = Regex("[\\p{L}\\p{M}0-9.·-]+")
private val bareCatalogAuthority = Regex("${bareCatalogDomain.pattern}(?::[0-9]+)?")

private fun isCatalogUrlQuery(value: String): Boolean =
    "://" in value || value.startsWith("http:", ignoreCase = true) || value.startsWith("https:", ignoreCase = true)

private fun schemeLessAuthority(value: String): String =
    value.substringBefore('/').substringBefore('?').substringBefore('#')

private fun isDomainLikeAuthority(authority: String): Boolean {
    val host = authority.substringBefore(':').removeSuffix(".")
    if (authority.any(Char::isWhitespace) || '.' !in host || !domainLikeQuery.matches(host)) return false
    val labels = host.split('.')
    val tld = labels.last()
    return tld.length >= 2 &&
        tld.any(Char::isLetter) &&
        !labels.all { it.length == 1 }
}

private fun isCatalogAddressQuery(value: String): Boolean =
    isCatalogUrlQuery(value) || isDomainLikeAuthority(schemeLessAuthority(value))

/** Parsing only: never resolve DNS, visit the address or derive launch authority from it. */
private fun absoluteCatalogHost(value: String): String? = runCatching {
    val uri = URI(value)
    uri.host?.takeIf {
        uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)
    }?.takeIf { uri.port == -1 || uri.port in 1..MAX_URL_PORT }?.lowercase(Locale.ROOT)?.removeSuffix(".")
}.getOrNull()

private fun catalogAddressHost(value: String): String? {
    val authority = schemeLessAuthority(value)
    // A scheme-less address is classified before folding and only its authority is relevant.
    // In particular, a URL embedded in the path/query cannot override the leading host.
    return when {
        isDomainLikeAuthority(authority) ->
            authority.takeIf { value.none(Char::isWhitespace) && bareCatalogAuthority.matches(it) }
                ?.let { absoluteCatalogHost("https://$it") }
        isCatalogUrlQuery(value) -> absoluteCatalogHost(value)
        else -> null
    }
}

/** Preserve the address/text distinction when the section cache replays its canonical query. */
internal fun canonicalCatalogSearch(value: String): String {
    val trimmed = value.trim()
    if (isCatalogAddressQuery(trimmed)) return "https://${catalogAddressHost(trimmed).orEmpty()}"
    val text = normalizeCatalogSearch(value).collapseSearchWhitespace()
    // Folding can turn unusual text into address syntax. Keep the original in that case.
    return if (isCatalogAddressQuery(text)) trimmed else text
}
