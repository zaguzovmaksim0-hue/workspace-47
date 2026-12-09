package dev.junta.firmamobile.catalog

/**
 * Search vocabulary, not procedure or launch metadata. IDs refer only to existing cards.
 * In particular the direct SEPE sede, not the general registry, handles unemployment claims.
 * TuSS and DEHú have no dedicated card in this catalog.
 */
internal object CatalogTaskAliases {
    internal class Intent(private val portalIds: Set<String>, val words: Set<String>) {
        // Other tokens must still describe this very row (e.g. "padrón Madrid").
        fun matches(id: String, query: List<String>, fields: List<String>): Boolean =
            id in portalIds && query.all { word -> word in words || fields.any { word in it } }
    }

    private fun tasks(vararg ids: String, phrases: String): List<Intent> {
        val destinations = ids.toSet()
        return phrases.split('|').map { phrase ->
            Intent(destinations, normalizeCatalogSearch(phrase).split(' ').toSet())
        }
    }

    // Only destinations whose bundled entry point actually serves these everyday tasks.
    internal val taskIntents = buildList {
        addAll(tasks("age-sepe-sede-directa", phrases = "paro|prestación|prestaciones|desempleo|subsidio|inem"))
        addAll(tasks("tgss-importass", phrases = "vida laboral|cotización|cotizaciones|importass"))
        addAll(tasks("age-mi-carpeta-ciudadana", phrases = "carpeta ciudadana|expedientes|notificaciones"))
        addAll(
            tasks(
                "age-sepe-sede-directa",
                phrases = "atur|prestació d'atur|langabezia|langabezia-prestazioa|desemprego|subsidio de desemprego",
            ),
        )
        addAll(
            tasks(
                "age-mi-carpeta-ciudadana",
                phrases = "notificacions|jakinarazpenak|expedients|espedienteak",
            ),
        )
        addAll(
            tasks(
                "age-muface-sede",
                phrases = "talonari de receptes",
            ),
        )
        addAll(
            tasks(
                "aeat-sede",
                phrases = "dades censals|datos censuais|zentsu-datuak",
            ),
        )
        addAll(
            tasks(
                "age-direccion-general-del-catastro",
                phrases = "cadastre|katastroa|discrepàncies cadastrals|discrepancias catastrais",
            ),
        )
    }

    private val byAnchor = taskIntents.groupBy { it.words.first() }

    /** A whole task word/phrase must be present: "iva" is not the task in "privado". */
    fun candidates(query: List<String>): List<Intent> = query.distinct()
        .flatMap { byAnchor[it].orEmpty() }
        .filter { query.containsAll(it.words) }
}
