package dev.junta.firmamobile.vidalaboral

/** Reference for interpreting codes in a Spanish vida laboral, not a list of contracts open for hiring. */
data class ContractInfo(
    val schedule: Schedule,
    val indefinite: Boolean,
    val description: String,
    val withdrawnInTable: Boolean = false,
)

/**
 * TGSS Sistema RED T-19, edition 01/2023, including historical entries.
 * Source: seg-social.es/wps/wcm/connect/wss/53104a0c-a484-4728-948f-7355385cf99d/
 * T19-Clave%2Bde%2BContrato%2Bde%2Btrabajo.pdf?MOD=AJPERES
 * General contribution groups: Orden PJC/297/2026 art. 3.
 * https://www.boe.es/buscar/doc.php?id=BOE-A-2026-7296
 * Unknown and malformed C.T./G.C. values stay unknown; never infer insurance from a prefix.
 */
object TgssCodes {
    fun contract(code: String): ContractInfo? = if (code.length == CONTRACT_LENGTH) contracts[code] else null

    fun contributionGroup(code: String): String? = if (code.length == GROUP_LENGTH) groups[code] else null

    private const val CONTRACT_LENGTH = 3
    private const val GROUP_LENGTH = 2

    private val groups = mapOf(
        "01" to "Ingenieros, licenciados y alta dirección incluida en el régimen",
        "02" to "Ingenieros técnicos, peritos y ayudantes titulados",
        "03" to "Jefaturas administrativas y de taller",
        "04" to "Ayudantes sin titulación",
        "05" to "Oficiales administrativos",
        "06" to "Subalternos",
        "07" to "Auxiliares administrativos",
        "08" to "Oficiales de primera y segunda",
        "09" to "Oficiales de tercera y especialistas",
        "10" to "Peones",
        "11" to "Menores de 18 años de cualquier categoría",
    )

    private val permanent = mapOf(
        "00" to "Ordinario",
        "09" to "Fomento del empleo estable por transformación",
        "30" to "Personas con discapacidad",
        "39" to "Transformación para personas con discapacidad",
        "50" to "Fomento del empleo estable inicial",
        "89" to "Conversión de contrato temporal",
    )

    private val temporary = mapOf(
        "01" to "Obra o servicio",
        "02" to "Circunstancias de la producción",
        "03" to "Inserción",
        "06" to "Administración pública: plan de recuperación o fondos europeos",
        "07" to "Artistas y personal técnico o auxiliar",
        "08" to "De carácter administrativo",
        "10" to "Sustitución o interinidad",
        "11" to "Personal docente e investigador universitario",
        "13" to "Deportistas profesionales",
        "18" to "Interinidad administrativa",
        "20" to "Práctica profesional",
        "21" to "Formación en alternancia",
        "30" to "Personas con discapacidad",
        "41" to "Relevo",
        "50" to "Fomento del empleo estable",
        "52" to "Empresas de inserción: personas desempleadas",
    )

    private val contracts = buildMap {
        val full = Schedule.FULL_TIME
        val part = Schedule.PART_TIME
        for ((suffix, description) in permanent) {
            put("1$suffix", ContractInfo(full, true, description))
            put("2$suffix", ContractInfo(part, true, description))
            put("3$suffix", ContractInfo(Schedule.FIXED_DISCONTINUOUS, true, description))
        }
        for ((suffix, description) in temporary) {
            val withdrawn = suffix == "01"
            put("4$suffix", ContractInfo(full, false, description, withdrawn))
            put("5$suffix", ContractInfo(part, false, description, withdrawn))
        }
        put("404", ContractInfo(full, false, "Predoctoral"))
        put("412", ContractInfo(full, false, "Acceso de personal investigador doctor"))
        put("500", ContractInfo(part, false, "Temporal ordinario"))
        put("540", ContractInfo(part, false, "Jubilación parcial"))
    }
}
