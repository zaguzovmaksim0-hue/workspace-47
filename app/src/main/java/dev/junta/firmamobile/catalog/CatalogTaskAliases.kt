package dev.junta.firmamobile.catalog

/**
 * Search vocabulary, not procedure or launch metadata. IDs refer only to existing cards.
 * In particular the direct SEPE sede, not the general registry, handles unemployment claims.
 * TuSS and DEHú have no dedicated card in this catalog.
 */
internal object CatalogTaskAliases {
    private const val FNMT = "age-fabrica-nacional-de-moneda-y-timbre-real-casa-de-la-moneda-fnmt-rcm"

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

    private val byAnchor = buildList {
        addAll(tasks("dgt-sede", phrases = "puntos|multas|multa|carnet|carné|tráfico|permiso de conducir"))
        addAll(tasks("age-sepe-sede-directa", phrases = "paro|prestación|prestaciones|desempleo|subsidio|inem"))
        addAll(tasks("tgss-importass", phrases = "vida laboral|cotización|cotizaciones|importass"))
        addAll(tasks("seguridad-social-sede", phrases = "pensiones|pensión|jubilación|tuss|tu seguridad social"))
        addAll(tasks("aeat-sede", phrases = "renta|irpf|hacienda|iva|agencia tributaria"))
        addAll(tasks(FNMT, phrases = "certificado digital|certificado fnmt|fnmt|ceres"))
        addAll(tasks("age-mi-carpeta-ciudadana", phrases = "carpeta ciudadana|expedientes|notificaciones|dehú"))
        addAll(tasks("madrid-sede", "sevilla-sede", phrases = "padrón|empadronamiento|ibi"))
        addAll(tasks("aeat-sede", "age-sepe-sede-directa", phrases = "cita previa"))
        addAll(tasks("tenerife-sede-electronica", phrases = "becas|beca"))
        // A qualified search can find the general Junta office without claiming it is a grant application.
        addAll(tasks("junta-andalucia-sede", phrases = "becas junta|becas andalucía"))
    }.groupBy { it.words.first() }

    /** A whole task word/phrase must be present: "iva" is not the task in "privado". */
    fun candidates(query: List<String>): List<Intent> = query.distinct()
        .flatMap { byAnchor[it].orEmpty() }
        .filter { query.containsAll(it.words) }
}
