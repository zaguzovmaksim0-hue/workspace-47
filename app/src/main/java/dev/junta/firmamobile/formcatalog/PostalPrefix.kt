package dev.junta.firmamobile.formcatalog

/**
 * Geographic hints only. A recognized prefix is not evidence that a five-digit postcode exists,
 * that mail can be delivered there, or that the holder lives in the named territory.
 */
internal data class PostalPrefix(
    val provinceCode: String,
    val province: String,
    val autonomyCode: String,
    val autonomy: String,
) {
    val source: String get() = FormCatalogSources.POSTAL
    val autonomousCity: Boolean get() = autonomyCode == "18" || autonomyCode == "19"
}

private const val POSTCODE_LENGTH = 5
private const val PROVINCE_DIGITS = 2

/** Accept only a complete five-ASCII-digit form value. Never coerce it to an integer. */
internal fun postalPrefixFor(postcode: String): PostalPrefix? =
    if (postcode.length == POSTCODE_LENGTH && postcode.all { it in '0'..'9' }) {
        postalPrefixes[postcode.take(PROVINCE_DIGITS)]
    } else {
        null
    }

// Fuente: INE, relación CODAUTO/CPRO. Nombres reordenados para su lectura, consulta 12/12/2026.
// https://www.ine.es/daco/daco42/codmun/cod_ccaa_provincia.htm · https://creativecommons.org/licenses/by/4.0/
// Basado en datos de la Agencia Estatal Boletín Oficial del Estado: https://www.boe.es
// BOE-A-1984-3487, art. 2 (10/02/1984) y BOE-A-1995-21835 (04/10/1995); ver FormCatalogSources.
private val postalPrefixes = listOf(
    PostalPrefix("01", "Araba/Álava", "16", "País Vasco"),
    PostalPrefix("02", "Albacete", "08", "Castilla-La Mancha"),
    PostalPrefix("03", "Alicante/Alacant", "10", "Comunitat Valenciana"),
    PostalPrefix("04", "Almería", "01", "Andalucía"),
    PostalPrefix("05", "Ávila", "07", "Castilla y León"),
    PostalPrefix("06", "Badajoz", "11", "Extremadura"),
    PostalPrefix("07", "Illes Balears", "04", "Illes Balears"),
    PostalPrefix("08", "Barcelona", "09", "Cataluña"),
    PostalPrefix("09", "Burgos", "07", "Castilla y León"),
    PostalPrefix("10", "Cáceres", "11", "Extremadura"),
    PostalPrefix("11", "Cádiz", "01", "Andalucía"),
    PostalPrefix("12", "Castellón/Castelló", "10", "Comunitat Valenciana"),
    PostalPrefix("13", "Ciudad Real", "08", "Castilla-La Mancha"),
    PostalPrefix("14", "Córdoba", "01", "Andalucía"),
    PostalPrefix("15", "A Coruña", "12", "Galicia"),
    PostalPrefix("16", "Cuenca", "08", "Castilla-La Mancha"),
    PostalPrefix("17", "Girona", "09", "Cataluña"),
    PostalPrefix("18", "Granada", "01", "Andalucía"),
    PostalPrefix("19", "Guadalajara", "08", "Castilla-La Mancha"),
    PostalPrefix("20", "Gipuzkoa", "16", "País Vasco"),
    PostalPrefix("21", "Huelva", "01", "Andalucía"),
    PostalPrefix("22", "Huesca", "02", "Aragón"),
    PostalPrefix("23", "Jaén", "01", "Andalucía"),
    PostalPrefix("24", "León", "07", "Castilla y León"),
    PostalPrefix("25", "Lleida", "09", "Cataluña"),
    PostalPrefix("26", "La Rioja", "17", "La Rioja"),
    PostalPrefix("27", "Lugo", "12", "Galicia"),
    PostalPrefix("28", "Madrid", "13", "Comunidad de Madrid"),
    PostalPrefix("29", "Málaga", "01", "Andalucía"),
    PostalPrefix("30", "Murcia", "14", "Región de Murcia"),
    PostalPrefix("31", "Navarra", "15", "Comunidad Foral de Navarra"),
    PostalPrefix("32", "Ourense", "12", "Galicia"),
    PostalPrefix("33", "Asturias", "03", "Principado de Asturias"),
    PostalPrefix("34", "Palencia", "07", "Castilla y León"),
    PostalPrefix("35", "Las Palmas", "05", "Canarias"),
    PostalPrefix("36", "Pontevedra", "12", "Galicia"),
    PostalPrefix("37", "Salamanca", "07", "Castilla y León"),
    PostalPrefix("38", "Santa Cruz de Tenerife", "05", "Canarias"),
    PostalPrefix("39", "Cantabria", "06", "Cantabria"),
    PostalPrefix("40", "Segovia", "07", "Castilla y León"),
    PostalPrefix("41", "Sevilla", "01", "Andalucía"),
    PostalPrefix("42", "Soria", "07", "Castilla y León"),
    PostalPrefix("43", "Tarragona", "09", "Cataluña"),
    PostalPrefix("44", "Teruel", "02", "Aragón"),
    PostalPrefix("45", "Toledo", "08", "Castilla-La Mancha"),
    PostalPrefix("46", "Valencia/València", "10", "Comunitat Valenciana"),
    PostalPrefix("47", "Valladolid", "07", "Castilla y León"),
    PostalPrefix("48", "Bizkaia", "16", "País Vasco"),
    PostalPrefix("49", "Zamora", "07", "Castilla y León"),
    PostalPrefix("50", "Zaragoza", "02", "Aragón"),
    PostalPrefix("51", "Ceuta", "18", "Ceuta"),
    PostalPrefix("52", "Melilla", "19", "Melilla"),
).associateBy { it.provinceCode }
