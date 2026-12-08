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

    private const val MAX_FIELD_LENGTH = 180
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")
    private val PREFIXES = listOf(
        "comunidad autonoma de ", "comunidad de ", "provincia de ", "provincia d ",
        "provincia da ", "provincia do ", "province of ",
    )

    // Five catalogue locales plus province and capital names from Spain's IGN nomenclátor.
    private val REGION_ALIASES: Map<String, PortalRegionCode> = buildMap {
        aliases(
            PortalRegionCode.ANDALUSIA,
            "Andalucía", "Andalusia", "Andaluzia", "Almería", "Cádiz", "Córdoba", "Granada", "Huelva",
            "Jaén", "Málaga", "Sevilla", "Seville",
        )
        aliases(
            PortalRegionCode.ARAGON,
            "Aragón", "Aragó", "Aragoi", "Huesca", "Teruel", "Zaragoza",
        )
        aliases(
            PortalRegionCode.ASTURIAS,
            "Principado de Asturias", "Principat d’Astúries", "Asturiasko Printzerria",
            "Principality of Asturias", "Asturias", "Asturies", "Oviedo", "Uviéu",
        )
        aliases(
            PortalRegionCode.CANTABRIA,
            "Cantabria", "Kantabria", "Santander",
        )
        aliases(
            PortalRegionCode.CASTILE_AND_LEON,
            "Castilla y León", "Castella i Lleó", "Gaztela eta Leon", "Castela e León", "Castile and León",
            "Castilla León", "Ávila", "Burgos", "León", "Palencia", "Salamanca", "Segovia", "Soria",
            "Valladolid", "Zamora",
        )
        aliases(
            PortalRegionCode.CASTILE_LA_MANCHA,
            "Castilla-La Mancha", "Castella-la Manxa", "Gaztela-Mantxa", "Castela-A Mancha",
            "Castile-La Mancha", "Albacete", "Ciudad Real", "Cuenca", "Guadalajara", "Toledo",
        )
        aliases(
            PortalRegionCode.CANARY_ISLANDS,
            "Canarias", "Canàries", "Kanariak", "Canary Islands", "Islas Canarias", "Illes Canàries",
            "Illas Canarias", "Kanariar Uharteak", "Las Palmas", "Santa Cruz de Tenerife",
            "Las Palmas de Gran Canaria",
        )
        aliases(
            PortalRegionCode.CATALONIA,
            "Cataluña", "Catalunya", "Katalunia", "Catalonia", "Barcelona", "Girona", "Gerona", "Lleida",
            "Lérida", "Tarragona", "Kataluña",
        )
        aliases(
            PortalRegionCode.EXTREMADURA,
            "Extremadura", "Estremadura", "Badajoz", "Cáceres", "Mérida",
        )
        aliases(
            PortalRegionCode.GALICIA,
            "Galicia", "Galizia", "Galiza", "A Coruña", "La Coruña", "Lugo", "Ourense", "Orense",
            "Pontevedra", "Santiago de Compostela",
        )
        aliases(
            PortalRegionCode.BALEARIC_ISLANDS,
            "Illes Balears", "Balear Uharteak", "Illas Baleares", "Balearic Islands", "Islas Baleares",
            "Baleares", "Balears", "Palma", "Palma de Mallorca",
        )
        aliases(
            PortalRegionCode.MURCIA,
            "Región de Murcia", "Regió de Múrcia", "Murtziako Eskualdea", "Rexión de Murcia",
            "Region of Murcia", "Murcia", "Murtzia",
        )
        aliases(
            PortalRegionCode.MADRID,
            "Comunidad de Madrid", "Comunitat de Madrid", "Madrilgo Erkidegoa", "Comunidade de Madrid",
            "Community of Madrid", "Madrid", "Madril",
        )
        aliases(
            PortalRegionCode.NAVARRE,
            "Comunidad Foral de Navarra", "Comunitat Foral de Navarra", "Nafarroako Foru Komunitatea",
            "Comunidade Foral de Navarra", "Chartered Community of Navarre", "Navarra", "Nafarroa",
            "Navarre", "Pamplona", "Iruña", "Iruñea",
        )
        aliases(
            PortalRegionCode.BASQUE_COUNTRY,
            "País Vasco", "País Basc", "Euskadi", "Basque Country", "Araba", "Álava", "Bizkaia", "Vizcaya",
            "Gipuzkoa", "Guipúzcoa", "Vitoria-Gasteiz", "Gasteiz", "Bilbao", "Bilbo", "Donostia",
            "San Sebastián", "Donostia-San Sebastián",
        )
        aliases(
            PortalRegionCode.LA_RIOJA,
            "La Rioja", "Errioxa", "A Rioxa", "Logroño",
        )
        aliases(
            PortalRegionCode.VALENCIAN_COMMUNITY,
            "Comunitat Valenciana", "Valentziako Erkidegoa", "Comunidade Valenciana",
            "Valencian Community", "Comunidad Valenciana", "Alicante", "Alacant", "Castellón", "Castelló",
            "Castelló de la Plana", "Castellón de la Plana", "Valencia",
        )
        aliases(
            PortalRegionCode.CEUTA,
            "Ciudad Autónoma de Ceuta", "Ciutat Autònoma de Ceuta", "Ceutako Hiri Autonomoa",
            "Cidade Autónoma de Ceuta", "Autonomous City of Ceuta", "Ceuta",
        )
        aliases(
            PortalRegionCode.MELILLA,
            "Ciudad Autónoma de Melilla", "Ciutat Autònoma de Melilla", "Melillako Hiri Autonomoa",
            "Cidade Autónoma de Melilla", "Autonomous City of Melilla", "Melilla",
        )
    }

    private fun MutableMap<String, PortalRegionCode>.aliases(region: PortalRegionCode, vararg names: String) {
        for (name in names.asSequence() + region.wireValue) {
            val previous = put(name.regionKey(), region)
            check(previous == null || previous == region)
        }
    }
}
