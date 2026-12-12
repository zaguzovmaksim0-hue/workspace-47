package dev.junta.firmamobile.signatureverify

/**
 * Require an issuer heading (or the exact AEAT verification footer) and a compatible code.
 * Length alone must never select a destination. CEA and CVE are not generic CSV aliases.
 *
 * AEAT (16): https://sede.agenciatributaria.gob.es/Sede/ayuda/consultas-informaticas/otros-servicios-ayuda-tecnica/cotejo-documentos-mediante-codigo-seguro-verificacion.html
 * SEPE (CSV 33, CVE 36): https://sede.sepe.gob.es/portalSede/procedimientos-y-servicios/personas/proteccion-por-desempleo/verificacion-documentos-codigo-seguro
 * Seguridad Social (CEA 30, not the separate 12-position ID): linked instructions, section 2,
 * https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/Serviciosverficacion/202746
 */
internal object CodePatterns {
    private const val AEAT_SIZE = 16
    private const val SEPE_CSV_SIZE = 33
    private const val SEPE_CVE_SIZE = 36
    private const val MIN_CODE_LENGTH = 12
    private const val CODE_GROUP = 4
    private const val FOOTER_GROUP = 5
    private val knownSizes = setOf(AEAT_SIZE, SEPE_CSV_SIZE, SEPE_CVE_SIZE)
    private const val CSV = """C\.?S\.?V\.?|C[ÓO]DIGO SEGURO DE VERIFICACI[ÓO]N(?: *\(CSV\))?"""
    private const val CVE = """CVE|C[ÓO]DIGO DE VERIFICACI[ÓO]N ELECTR[ÓO]NIC[OA](?: *\(CVE\))?"""
    private const val CEA = """CEA|C[ÓO]DIGO CEA|C[ÓO]DIGO ELECTR[ÓO]NICO DE AUTENTICIDAD(?: *\(CEA\))?"""
    private const val TAX_FOOTER = """\s{1,8}(?i:en)\s{1,8}https://sede\.agenciatributaria\.gob\.es/?\.?(?=$|\s)"""
    private const val END = """(?=$|[\s,;|)]|\.(?=$|\s))"""
    private const val GROUPS = """[A-Za-z0-9]{5}(?:-[A-Za-z0-9]{5}){5}"""
    private val ceaShape = Regex("""[A-Za-z0-9]{30}|$GROUPS""")
    private val valueShape = Regex("""[A-Za-z0-9]{12,64}|[A-Za-z0-9]{3,16}(?:-[A-Za-z0-9]{3,16}){1,7}""")
    private val labelled = Regex(
        """(?:^|[\s|;(])(?iu:($CSV)|($CVE)|($CEA))(?:[ \t]{0,8}[:=]\s{0,8}|\s{1,8})""" +
            """([A-Za-z0-9-]{12,64})$END($TAX_FOOTER)?""",
    )
    private val ceaTable = Regex(
        """(?iu:Id\.? +CEA:? +Fecha:? +C[óo]digo +CEA:? +P[áa]gina:?)\s{1,8}""" +
            """[A-Za-z0-9]{12} +[0-9]{2}/[0-9]{2}/[0-9]{4} +($GROUPS|[A-Za-z0-9]{30})$END""",
    )
    private val headers = mapOf(
        Checker.AEAT to heading("""AEAT|Agencia (?:Estatal de Administraci[óo]n )?Tributaria(?: \(AEAT\))?"""),
        Checker.SEPE to heading("""SEPE|Servicio P[úu]blico de Empleo Estatal(?: \(SEPE\))?"""),
        Checker.SEGURIDAD_SOCIAL to heading(
            """INSS|TGSS|(?:(?:Instituto Nacional|Tesorer[íi]a General) de la )?Seguridad Social""",
        ),
    )

    private fun heading(name: String) = Regex("""(?imu)^[ \t]*(?:$name)[ \t]*$""")

    fun issuers(text: CharSequence): List<Checker> = headers.filterValues { it.containsMatchIn(text) }.keys.toList()

    fun forEach(text: CharSequence, emit: (VerificationCodeKind, String, Boolean) -> Unit) {
        for (match in labelled.findAll(text)) {
            val kind = when {
                match.groups[1] != null -> VerificationCodeKind.CSV
                match.groups[2] != null -> VerificationCodeKind.CVE
                else -> VerificationCodeKind.CEA
            }
            val code = match.groupValues[CODE_GROUP]
            val taxFooter = kind == VerificationCodeKind.CSV && match.groups[FOOTER_GROUP] != null
            if (valid(kind, code)) emit(kind, code, taxFooter)
        }
        for (match in ceaTable.findAll(text)) emit(VerificationCodeKind.CEA, match.groupValues[1], false)
    }

    private fun valid(kind: VerificationCodeKind, code: String): Boolean = when (kind) {
        VerificationCodeKind.CEA -> ceaShape.matches(code)
        else -> code.length >= MIN_CODE_LENGTH && valueShape.matches(code) &&
            (code.length in knownSizes || code.any(Char::isDigit) && code.any(Char::isLetter))
    }

    fun checker(hint: Checker, kind: VerificationCodeKind, code: String): Checker {
        val csv = kind == VerificationCodeKind.CSV
        val cve = kind == VerificationCodeKind.CVE
        val matches = when (hint) {
            Checker.AEAT -> csv && code.length == AEAT_SIZE && '-' !in code
            Checker.SEPE -> '-' !in code && (csv && code.length == SEPE_CSV_SIZE || cve && code.length == SEPE_CVE_SIZE)
            Checker.SEGURIDAD_SOCIAL -> kind == VerificationCodeKind.CEA && ceaShape.matches(code)
            Checker.UNKNOWN -> false
        }
        return if (matches) hint else Checker.UNKNOWN
    }
}
