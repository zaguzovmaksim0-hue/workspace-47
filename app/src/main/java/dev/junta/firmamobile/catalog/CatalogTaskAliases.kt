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
        // Everyday procedure vocabulary in es, en, ca, eu and gl (in that order).
        // Public registration information only, not a new login or signing capability.
        addAll(
            tasks(
                "age-clave-portal",
                phrases = "cl@ve|registro en clave|registro en cl@ve|" +
                    "register for clave|register for cl@ve|" +
                    "registre a clave|registre a cl@ve|" +
                    "clave sisteman erregistratu|cl@ve sisteman erregistratu|" +
                    "rexistro en clave|rexistro en cl@ve",
            ),
        )
        addAll(
            tasks(
                "age-sepe-sede-directa",
                phrases = "prestación por desempleo|solicitar el paro|" +
                    "unemployment benefit|unemployment benefits|" +
                    "prestació per desocupació|subsidi d'atur|" +
                    "langabezia prestazioa|langabezia-sorospena|" +
                    "prestación por desemprego|subsidio por desemprego",
            ),
        )
        addAll(
            tasks(
                "tgss-importass",
                phrases = "informe de vida laboral|bases de cotización|" +
                    "employment history|contribution record|" +
                    "cotitzacions|bases de cotització|" +
                    "lan-bizitza|kotizazio-oinarriak|" +
                    "informe da vida laboral|cotizacións",
            ),
        )
        // Natural-language forms refer to the same two services. Keep every word
        // scoped to its audited phrase rather than globally discarding short words.
        addAll(
            tasks(
                "age-sepe-sede-directa",
                phrases = "pedir el paro|cómo pedir el paro|" +
                    "apply for unemployment benefits|how to apply for unemployment benefits|" +
                    "demanar l'atur|com demanar l'atur|" +
                    "langabezia prestazioa eskatu|nola eskatu langabezia prestazioa|" +
                    "solicitar o paro|como solicitar o paro",
            ),
        )
        addAll(
            tasks(
                "tgss-importass",
                phrases = "mi vida laboral|my work history|la meva vida laboral|nire lan-bizitza|a miña vida laboral",
            ),
        )
        addAll(
            tasks(
                "aeat-sede",
                phrases = "datos censales|mis datos censales|" +
                    "census data|tax census|" +
                    "les meves dades censals|cens tributari|" +
                    "errolda datuak|zerga errolda|" +
                    "os meus datos censuais|censo tributario",
            ),
        )
        addAll(
            tasks(
                "age-mi-carpeta-ciudadana",
                phrases = "notificaciones oficiales|mis expedientes|" +
                    "official notifications|my administrative files|" +
                    "notificacions oficials|els meus expedients|" +
                    "jakinarazpen ofizialak|nire espedienteak|" +
                    "notificacións oficiais|os meus expedientes",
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
