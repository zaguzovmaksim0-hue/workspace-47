package dev.junta.firmamobile.catalog.scenarios

import java.net.URI
import java.text.Normalizer
import java.util.Locale

private const val SCORE_EXACT_OFFICIAL_HOST = 30
private const val SCORE_EXACT_HINT = 20
private const val SCORE_SUBDOMAIN_HINT = 10
private const val SCORE_OFFICIAL_PATH_BONUS = 50
private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}.]+")

/**
 * Curated offline catalog of the top 8 Spanish e-Gov procedures ("В 1 клик" quick recipes),
 * with multilingual search, category filtering, and official host matching helpers.
 */
object GuidedScenarioCatalog {

    val all: List<GuidedScenario> = GUIDED_SCENARIO_DEFINITIONS

    private val byIdMap: Map<String, GuidedScenario> = all.associateBy { it.id.value }

    fun findById(id: GuidedScenarioId): GuidedScenario? = byIdMap[id.value]

    fun findById(rawId: String): GuidedScenario? = byIdMap[rawId.trim().lowercase(Locale.ROOT)]

    fun filterByCategory(category: GuidedScenarioCategory?): List<GuidedScenario> =
        if (category == null) all else all.filter { it.category == category }

    fun search(
        query: String,
        locale: ScenarioLocale = ScenarioLocale.ES,
        category: GuidedScenarioCategory? = null,
    ): List<GuidedScenario> {
        val scoped = filterByCategory(category)
        val tokens = tokenize(query)
        return if (tokens.isEmpty()) {
            scoped
        } else {
            scoped.filter { scenario ->
                val searchableFields = buildSearchableCorpus(scenario, locale)
                tokens.all { token -> searchableFields.any { field -> token in field } }
            }
        }
    }

    /**
     * Finds all scenarios whose [GuidedScenario.domainHints] match [hostOrUrl] (exact host or
     * valid subdomain boundary). Rejects empty or malformed hosts.
     */
    fun findByHost(hostOrUrl: String): List<GuidedScenario> {
        val normalizedHost = extractNormalizedHost(hostOrUrl) ?: return emptyList()
        return all.filter { scenario ->
            scenario.domainHints.any { hint -> hostMatchesHint(normalizedHost, hint) }
        }
    }

    /**
     * Finds all scenarios matching the given HTTPS [url], ordered with the most specific URL/host
     * match first (e.g. distinguishing multiple AEAT procedures by path prefix).
     */
    fun findByUrl(url: String): List<GuidedScenario> {
        val uri = parseHttpsUri(url)
        val host = uri?.host?.lowercase(Locale.ROOT)?.trimEnd('.')
        return if (uri == null || host.isNullOrEmpty()) {
            emptyList()
        } else {
            val path = uri.path.orEmpty().lowercase(Locale.ROOT)
            all.mapIndexedNotNull { index, scenario ->
                val score = urlMatchScore(scenario, host, path)
                if (score > 0) Triple(scenario, score, index) else null
            }.sortedWith(
                compareByDescending<Triple<GuidedScenario, Int, Int>> { it.second }.thenBy { it.third },
            ).map { it.first }
        }
    }

    /** Returns the highest-priority scenario matching [url], or `null` if no official host matches. */
    fun findBestMatchForUrl(url: String): GuidedScenario? = findByUrl(url).firstOrNull()
}

private fun urlMatchScore(scenario: GuidedScenario, host: String, path: String): Int {
    val exactOfficialHost = scenario.officialUrl.host.equals(host, ignoreCase = true)
    val exactHint = scenario.domainHints.any { it == host }
    val subdomainHint = scenario.domainHints.any { hostMatchesHint(host, it) }
    val baseScore = when {
        exactOfficialHost -> SCORE_EXACT_OFFICIAL_HOST
        exactHint -> SCORE_EXACT_HINT
        subdomainHint -> SCORE_SUBDOMAIN_HINT
        else -> 0
    }
    val officialPath = scenario.officialUrl.path.orEmpty().lowercase(Locale.ROOT).trimEnd('/')
    val pathBonus = if (baseScore > 0 && officialPath.isNotEmpty() && path.trimEnd('/').startsWith(officialPath)) {
        SCORE_OFFICIAL_PATH_BONUS
    } else {
        0
    }
    return baseScore + pathBonus
}

private fun parseHttpsUri(raw: String): URI? =
    raw.trim()
        .takeIf(String::isNotEmpty)
        ?.let { runCatching { URI(it) }.getOrNull() }
        ?.takeIf { it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() }

private fun extractNormalizedHost(raw: String): String? {
    val trimmed = raw.trim()
    val candidate = when {
        trimmed.isEmpty() -> null
        "://" in trimmed -> parseHttpsUri(trimmed)?.host
        else -> trimmed
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
    }
    return candidate
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.trimEnd('.')
        ?.takeIf { it.isNotEmpty() && '.' in it && it.none(Char::isWhitespace) }
}

private fun hostMatchesHint(host: String, hint: String): Boolean =
    host == hint || host.endsWith(".$hint")

private fun buildSearchableCorpus(scenario: GuidedScenario, locale: ScenarioLocale): List<String> = buildList {
    add(normalize(scenario.titleFor(locale)))
    add(normalize(scenario.summaryFor(locale)))
    add(normalize(scenario.category.labelFor(locale)))
    add(normalize(scenario.authority))
    addAll(scenario.title.allValues().map(::normalize))
    addAll(scenario.summary.allValues().map(::normalize))
    addAll(scenario.category.label.allValues().map(::normalize))
    addAll(scenario.keywords.map(::normalize))
    addAll(scenario.domainHints.map(::normalize))
    scenario.steps.forEach { step ->
        add(normalize(step.instructionFor(locale)))
        step.originalButtonLabel?.let { add(normalize(it)) }
    }
}

private fun tokenize(input: String): List<String> =
    normalize(input).split(' ').filter(String::isNotBlank)

private fun normalize(text: String): String {
    val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    val withoutDiacritics = DIACRITICS_REGEX.replace(decomposed, "")
    return NON_ALNUM_REGEX.replace(withoutDiacritics, " ").trim()
}
