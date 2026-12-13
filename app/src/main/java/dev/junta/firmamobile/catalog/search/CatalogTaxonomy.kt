package dev.junta.firmamobile.catalog.search

import android.content.res.Resources
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalGovernmentLevel
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PublicJsonObject
import dev.junta.firmamobile.catalog.PublicStrictJson
import java.io.IOException
import java.util.Locale

enum class CatalogTopic(val key: String) {
    TAXES("taxes"), WORK("work"), DRIVING("driving"), RESIDENCY("residency"), HOUSING("housing"), GENERAL("general"),
}

/** The taxonomy can name existing cards only. It is not a profile, a URL source or an authority to launch. */
internal class CatalogTaxonomy(
    val copy: CatalogCopy,
    val topics: Map<CatalogTopic, Set<PortalId>>,
    val routes: List<CatalogRoute>,
)

internal class CatalogRoute(
    val key: String,
    val labels: Map<String, List<String>>,
    val targets: Set<PortalId>,
    val phrases: Set<Set<String>>,
    val reason: CatalogMatchReason,
)

internal class CatalogCopy(private val translations: Map<String, Map<String, String>>) {
    fun get(locale: Locale, key: String): String = translations.forLocale(locale).getValue(key)
}

/** Subjects are bundled and translated. Never repeat a query, URL, score or diagnostic as a reason. */
internal class CatalogMatchReason(
    private val copy: CatalogCopy,
    private val subjects: Map<String, String>? = null,
    val related: Boolean = false,
) {
    fun text(locale: Locale): String = if (subjects == null) {
        copy.get(locale, "similar")
    } else {
        copy.get(locale, if (related) "related" else "service").replace("{topic}", subjects.forLocale(locale))
    }
}

private fun <T : Any> Map<String, T>.forLocale(locale: Locale): T = get(locale.language) ?: getValue("es")

/** Missing or invalid enrichment disables only discovery extras, not the original catalog. */
internal class CatalogTaxonomyReader(cards: List<PortalCatalogItem>) {
    private val byId = cards.associateBy { it.portalId }

    fun load(resources: Resources): CatalogTaxonomy? = try {
        val raw = resources.openRawResource(R.raw.catalog_search_taxonomy_v1).bufferedReader().use { reader ->
            val buffer = CharArray(DEFAULT_BUFFER_SIZE)
            buildString {
                var count = reader.read(buffer)
                while (count > 0) {
                    require(length + count <= MAX_SOURCE)
                    append(buffer, 0, count)
                    count = reader.read(buffer)
                }
            }
        }
        parse(raw)
    } catch (_: IOException) {
        null
    } catch (_: Resources.NotFoundException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    fun parse(raw: String): CatalogTaxonomy {
        require(raw.length <= MAX_SOURCE)
        val root = PublicStrictJson(raw).parse().obj("taxonomy")
        root.exact("version", "copy", "regions", "intents")
        require(root.int("version") == 1)
        val copy = parseCopy(root.child("copy"))
        val topics = parseTopics(root.child("regions"))
        val unique = mutableSetOf<String>()
        val routes = root.array("intents").map { value ->
            val entry = value.obj("intent")
            require(KEY.matches(entry.string("key")) && unique.add(entry.string("key")))
            parseIntent(entry, copy)
        }
        require(routes.isNotEmpty())
        return CatalogTaxonomy(copy, topics, routes)
    }

    private fun parseTopics(regions: PublicJsonObject): Map<CatalogTopic, Set<PortalId>> {
        val topics = CatalogTopic.entries.associateWith { mutableSetOf<PortalId>() }
        for ((region, value) in regions.values) {
            val group = value.obj("region")
            require(group.values.isNotEmpty())
            for (key in group.values.keys) {
                val topic = requireNotNull(CatalogTopic.entries.find { it.key == key })
                val members = group.ids(key)
                require(members.all { byId[it]?.regionCode?.wireValue == region })
                topics.getValue(topic).addAll(members)
            }
        }
        require(topics.values.none { it.isEmpty() } && topics.values.flatten().toSet() == byId.keys)
        return topics
    }

    private fun parseIntent(entry: PublicJsonObject, copy: CatalogCopy): CatalogRoute {
        entry.exact("key", "kind", "targets", "terms", "codes")
        val kind = entry.string("kind")
        val targets = entry.ids("targets")
        require(kind in setOf("service", "related", "municipal") && byId.keys.containsAll(targets))
        if (kind == "municipal") require(targets.all { byId.getValue(it).isTownHall() })
        val terms = entry.child("terms")
        require(terms.values.keys == LANGUAGES)
        val subjects = LANGUAGES.associateWith { language ->
            terms.array(language).map { phrase -> checkedText(phrase.string()) }.also { require(it.isNotEmpty()) }
        }
        val codes = entry.array("codes").map {
            checkedText(it.string()).also { code -> require(code.any(Char::isDigit)) }
        }
        val phrases = (subjects.values.flatten() + codes).mapTo(linkedSetOf()) {
            CatalogWords.tokens(it).toSet().also { words -> require(words.isNotEmpty()) }
        }
        val reason = CatalogMatchReason(copy, subjects.mapValues { it.value.first() }, kind != "service")
        return CatalogRoute(entry.string("key"), subjects, targets, phrases, reason)
    }

    private fun parseCopy(copy: PublicJsonObject): CatalogCopy {
        require(copy.values.keys == LANGUAGES)
        return CatalogCopy(LANGUAGES.associateWith { language ->
            val labels = copy.child(language)
            require(labels.values.keys == LABELS)
            labels.values.mapValues { (key, value) ->
                val placeholder = when (key) {
                    "remove", "service", "related" -> "{topic}"
                    "across" -> "{count}"
                    else -> ""
                }
                val label = value.string()
                require(placeholder in label)
                checkedText(label.replaceFirst(placeholder, ""))
                label
            }
        })
    }

    private fun PortalCatalogItem.isTownHall(): Boolean =
        governmentLevel == PortalGovernmentLevel.LOCAL_ADMINISTRATION &&
            organization.startsWith("Ayuntamiento de ")

    private fun checkedText(value: String): String {
        require(value.isNotBlank() && value.length <= MAX_LABEL)
        require(value.none { it.isISOControl() || it in "{}/%\\<>" || it.category == CharCategory.FORMAT })
        return value
    }

    private fun PublicJsonObject.child(key: String) = requireNotNull(values[key]).obj(key)

    private fun PublicJsonObject.ids(key: String): Set<PortalId> {
        val ids = array(key).map { PortalId(it.string()) }
        return ids.toSet().also { require(it.isNotEmpty() && it.size == ids.size) }
    }

    private companion object {
        const val MAX_SOURCE = 96 * 1_024
        const val MAX_LABEL = 100
        val KEY = Regex("[a-z][a-z0-9-]{1,39}")
        val LANGUAGES = setOf("es", "ca", "eu", "gl", "en")
        val LABELS = CatalogTopic.entries.map { it.key }.toSet() + setOf(
            "remove", "service", "related", "similar", "across", "noLocal", "retained", "allTopics",
        )
    }
}
