package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.filteredBy
import dev.junta.firmamobile.catalog.isPersonal
import java.text.NumberFormat
import java.util.Locale

/** Count the actual all-Spain projection of the same ranked, already topic-filtered candidates. */
internal class CatalogNationalEscape private constructor(
    val total: Int,
    private val copy: CatalogCopy,
) {
    fun label(locale: Locale): String {
        val localized = NumberFormat.getIntegerInstance(locale).format(total)
        return copy.get(locale, "across").replace("{count}", localized)
    }

    fun title(locale: Locale): String = copy.get(locale, "noLocal")

    fun hint(locale: Locale): String = copy.get(locale, "retained")

    /** The scope setter is the only available action. No query, filter or saved-list setter is accepted. */
    fun expand(selectScope: (PortalCatalogRegionScope) -> Unit) {
        selectScope(PortalCatalogRegionScope.ALL)
    }

    companion object {
        fun resolve(query: PortalCatalogQuery, hits: CatalogMatches, copy: CatalogCopy): CatalogNationalEscape? {
            val scoped = query.regionScope == PortalCatalogRegionScope.SELECTED_AND_NATIONAL &&
                query.selectedRegion != null && !query.filter.isPersonal
            if (!scoped || hits.cards.filteredBy(query).isNotEmpty()) return null
            val nationwide = query.copy(regionScope = PortalCatalogRegionScope.ALL)
            val ids = hits.cards.filteredBy(nationwide).mapTo(mutableSetOf()) { it.portalId }
            return if (ids.isEmpty()) null else CatalogNationalEscape(ids.size, copy)
        }
    }
}
