package dev.junta.firmamobile.catalog.scenarios

import androidx.annotation.StringRes
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.catalog.search.CatalogTopic
import java.net.URI
import java.util.Locale

/** Stable identifier for an offline guided e-Gov scenario. */
@JvmInline
value class GuidedScenarioId(val value: String) {
    init {
        require(ID_PATTERN.matches(value)) {
            "Invalid GuidedScenarioId '$value': must match ${ID_PATTERN.pattern}"
        }
    }

    private companion object {
        val ID_PATTERN = Regex("[a-z0-9][a-z0-9-]{0,95}")
    }
}

internal enum class GuidedScenarioCategory(val topic: CatalogTopic) {
    SOCIAL_SECURITY(CatalogTopic.WORK),
    TAX_AGENCY(CatalogTopic.TAXES),
    CITIZEN_FOLDER(CatalogTopic.GENERAL),
    NOTIFICATIONS(CatalogTopic.GENERAL),
    IMMIGRATION(CatalogTopic.RESIDENCY),
    TRAFFIC(CatalogTopic.DRIVING),
    CERTIFICATES(CatalogTopic.GENERAL),
}

/** Instructions and quoted Spanish portal controls live in the five resource bundles. */
internal data class GuidedScenario(
    val id: GuidedScenarioId,
    val category: GuidedScenarioCategory,
    val officialUrl: URI,
    val domainHints: Set<String>,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val steps: List<Int>,
) {
    init {
        require(PublicBrowserAddress.parse(officialUrl.toString()) == officialUrl)
        require(officialUrl.host in domainHints)
        require(domainHints.all { it.isNotBlank() && it == it.lowercase(Locale.ROOT) && "://" !in it })
        require(steps.size in MIN_STEPS..MAX_STEPS && steps.distinct().size == steps.size)
    }

    companion object {
        const val MIN_STEPS = 3
        const val MAX_STEPS = 4
    }
}
