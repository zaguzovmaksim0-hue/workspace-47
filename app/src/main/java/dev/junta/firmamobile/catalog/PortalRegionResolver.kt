package dev.junta.firmamobile.catalog

import java.text.Normalizer
import java.util.Locale

data class RegionAddress(
    val countryCode: String?,
    val adminArea: String?,
    val subAdminArea: String?,
    val locality: String?,
)

object PortalRegionResolver {
    fun resolve(address: RegionAddress): PortalRegionCode? {
        if (!address.countryCode?.trim().equals("ES", ignoreCase = true)) return null
        return sequenceOf(address.adminArea, address.subAdminArea, address.locality)
            .filterNotNull()
            .firstNotNullOfOrNull(::resolveField)
    }

    private fun resolveField(value: String): PortalRegionCode? {
        if (value.length > MAX_FIELD_LENGTH) return null
        // IGN names such as Araba/Álava are synonyms, not two alternative regions.
        val parts = value.split('/')
        return parts.map { part -> part.aliasCandidates().firstNotNullOfOrNull(REGION_ALIASES::get) }
            .distinct().singleOrNull()
    }

    private fun String.aliasCandidates(): Sequence<String> {
        val normalized = regionKey()
        return sequenceOf(normalized, normalized.removeSuffix(" province")) +
            PREFIXES.asSequence().filter(normalized::startsWith).map(normalized::removePrefix)
    }

    private fun String.regionKey(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase(Locale.ROOT)
        .replace(NON_ALPHANUMERIC, " ")
        .trim()

    /**
     * Suggestions for the manual territory picker only. Do not use these prefixes for
     * geolocation or add province names to every portal in the corresponding region.
     */
    internal fun pickerSuggestions(value: String): Set<PortalRegionCode> {
        if (value.length !in MIN_PICKER_PREFIX..MAX_FIELD_LENGTH) return emptySet()
        val key = value.regionKey()
        return when {
            key.length < MIN_PICKER_PREFIX -> emptySet()
            '/' in value -> setOfNotNull(resolveField(value))
            else -> buildSet {
                resolveField(value)?.let(::add)
                pickerNames.forEach { (name, region) -> if (name.startsWith(key)) add(region) }
            }
        }
    }

    private const val MIN_PICKER_PREFIX = 3
    private const val MAX_FIELD_LENGTH = 180
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")
    private val PREFIXES = listOf(
        "comunidad autonoma de ", "comunidad de ", "provincia de ", "provincia d ",
        "provincia da ", "provincia do ", "province of ",
    )

    // Index territory titles, not every province name: a search for Cádiz must not return all of Andalucía.
    internal fun searchNames(region: PortalRegionCode): List<String> = REGION_NAMES.getValue(region)

    private val REGION_NAMES = mapOf(
        PortalRegionCode.SPAIN to listOf(
            "Toda España", "Tot Espanya", "Espainia osoa", "All of Spain", "AGE", "Administración General del Estado",
        ),
        PortalRegionCode.ANDALUSIA to listOf(
            "Andalucía", "Andalusia", "Andaluzia",
        ),
        PortalRegionCode.ARAGON to listOf(
            "Aragón", "Aragó", "Aragoi",
        ),
        PortalRegionCode.ASTURIAS to listOf(
            "Principado de Asturias", "Principat d’Astúries", "Asturiasko Printzerria",
            "Principality of Asturias", "Asturias", "Asturies",
        ),
        PortalRegionCode.CANTABRIA to listOf(
            "Cantabria", "Kantabria",
        ),
        PortalRegionCode.CASTILE_AND_LEON to listOf(
            "Castilla y León", "Castella i Lleó", "Gaztela eta Leon", "Castela e León", "Castile and León",
            "Castilla León",
        ),
        PortalRegionCode.CASTILE_LA_MANCHA to listOf(
            "Castilla-La Mancha", "Castella-la Manxa", "Gaztela-Mantxa", "Castela-A Mancha",
            "Castile-La Mancha",
        ),
        PortalRegionCode.CANARY_ISLANDS to listOf(
            "Canarias", "Canàries", "Kanariak", "Canary Islands", "Islas Canarias", "Illes Canàries",
            "Illas Canarias", "Kanariar Uharteak",
        ),
        PortalRegionCode.CATALONIA to listOf(
            "Cataluña", "Catalunya", "Katalunia", "Catalonia", "Kataluña",
        ),
        PortalRegionCode.EXTREMADURA to listOf(
            "Extremadura", "Estremadura",
        ),
        PortalRegionCode.GALICIA to listOf(
            "Galicia", "Galizia", "Galiza",
        ),
        PortalRegionCode.BALEARIC_ISLANDS to listOf(
            "Illes Balears", "Balear Uharteak", "Illas Baleares", "Balearic Islands", "Islas Baleares",
            "Baleares", "Balears",
        ),
        PortalRegionCode.MURCIA to listOf(
            "Región de Murcia", "Regió de Múrcia", "Murtziako Eskualdea", "Rexión de Murcia",
            "Region of Murcia", "Murcia", "Murtzia",
        ),
        PortalRegionCode.MADRID to listOf(
            "Comunidad de Madrid", "Comunitat de Madrid", "Madrilgo Erkidegoa", "Comunidade de Madrid",
            "Community of Madrid", "Madrid", "Madril",
        ),
        PortalRegionCode.NAVARRE to listOf(
            "Comunidad Foral de Navarra", "Comunitat Foral de Navarra", "Nafarroako Foru Komunitatea",
            "Comunidade Foral de Navarra", "Chartered Community of Navarre", "Navarra", "Nafarroa", "Navarre",
        ),
        PortalRegionCode.BASQUE_COUNTRY to listOf(
            "País Vasco", "País Basc", "Euskadi", "Basque Country",
        ),
        PortalRegionCode.LA_RIOJA to listOf(
            "La Rioja", "Errioxa", "A Rioxa",
        ),
        PortalRegionCode.VALENCIAN_COMMUNITY to listOf(
            "Comunitat Valenciana", "Valentziako Erkidegoa", "Comunidade Valenciana", "Valencian Community",
            "Comunidad Valenciana",
        ),
        PortalRegionCode.CEUTA to listOf(
            "Ciudad Autónoma de Ceuta", "Ciutat Autònoma de Ceuta", "Ceutako Hiri Autonomoa",
            "Cidade Autónoma de Ceuta", "Autonomous City of Ceuta", "Ceuta",
        ),
        PortalRegionCode.MELILLA to listOf(
            "Ciudad Autónoma de Melilla", "Ciutat Autònoma de Melilla", "Melillako Hiri Autonomoa",
            "Cidade Autónoma de Melilla", "Autonomous City of Melilla", "Melilla",
        ),
    )

    // Only subnational territories are geolocation results; include their province and capital alternatives.
    private val REGION_ALIASES: Map<String, PortalRegionCode> = buildMap {
        REGION_NAMES.forEach { (region, names) ->
            if (region != PortalRegionCode.SPAIN) registerNames(region, names)
        }
        aliases(
            PortalRegionCode.ANDALUSIA,
            "Almería", "Cádiz", "Córdoba", "Granada", "Huelva", "Jaén", "Málaga", "Sevilla", "Seville",
        )
        aliases(
            PortalRegionCode.ARAGON,
            "Huesca", "Teruel", "Zaragoza",
        )
        aliases(
            PortalRegionCode.ASTURIAS,
            "Oviedo", "Uviéu",
        )
        aliases(
            PortalRegionCode.CANTABRIA,
            "Santander",
        )
        aliases(
            PortalRegionCode.CASTILE_AND_LEON,
            "Ávila", "Burgos", "León", "Palencia", "Salamanca", "Segovia", "Soria", "Valladolid", "Zamora",
        )
        aliases(
            PortalRegionCode.CASTILE_LA_MANCHA,
            "Albacete", "Ciudad Real", "Cuenca", "Guadalajara", "Toledo",
        )
        aliases(
            PortalRegionCode.CANARY_ISLANDS,
            "Las Palmas", "Santa Cruz de Tenerife", "Las Palmas de Gran Canaria",
        )
        aliases(
            PortalRegionCode.CATALONIA,
            "Barcelona", "Girona", "Gerona", "Lleida", "Lérida", "Tarragona",
        )
        aliases(
            PortalRegionCode.EXTREMADURA,
            "Badajoz", "Cáceres", "Mérida",
        )
        aliases(
            PortalRegionCode.GALICIA,
            "A Coruña", "La Coruña", "Lugo", "Ourense", "Orense", "Pontevedra", "Santiago de Compostela",
        )
        aliases(
            PortalRegionCode.BALEARIC_ISLANDS,
            "Palma", "Palma de Mallorca",
        )
        aliases(
            PortalRegionCode.NAVARRE,
            "Pamplona", "Iruña", "Iruñea",
        )
        aliases(
            PortalRegionCode.BASQUE_COUNTRY,
            "Araba", "Álava", "Bizkaia", "Vizcaya", "Gipuzkoa", "Guipúzcoa", "Vitoria-Gasteiz", "Gasteiz",
            "Bilbao", "Bilbo", "Donostia", "San Sebastián", "Donostia-San Sebastián",
        )
        aliases(
            PortalRegionCode.LA_RIOJA,
            "Logroño",
        )
        aliases(
            PortalRegionCode.VALENCIAN_COMMUNITY,
            "Alicante", "Alacant", "Castellón", "Castelló", "Castelló de la Plana", "Castellón de la Plana",
            "Valencia",
        )
    }

    // Official country-wide terms belong in the picker, never in automatic location results.
    private val pickerNames by lazy {
        REGION_ALIASES.filterNot { (name, region) -> name == region.wireValue.regionKey() } +
            REGION_NAMES.getValue(PortalRegionCode.SPAIN).associate { it.regionKey() to PortalRegionCode.SPAIN }
    }

    private fun MutableMap<String, PortalRegionCode>.aliases(region: PortalRegionCode, vararg names: String) =
        registerNames(region, names.asList())

    private fun MutableMap<String, PortalRegionCode>.registerNames(region: PortalRegionCode, names: List<String>) {
        for (name in names.asSequence() + region.wireValue) {
            val previous = put(name.regionKey(), region)
            check(previous == null || previous == region)
        }
    }
}
