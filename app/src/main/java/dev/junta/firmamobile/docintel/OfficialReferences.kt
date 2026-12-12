package dev.junta.firmamobile.docintel

import java.util.Locale

/** Recognition only: in particular a printed CSV or NRC does not prove authenticity or payment. */
internal object OfficialReferences {
    private val tagged = Regex("""([^:]{2,55}): *([A-Za-z0-9][A-Za-z0-9./-]{3,47})""")
    private val csv = Regex("""[a-zA-Z0-9]{12,40}|[a-zA-Z0-9]{3,10}(?:-[a-zA-Z0-9]{3,10}){2,5}""")
    private val cve = Regex("""BOE-[A-Z]-[0-9]{4}-[0-9]{1,7}|[0-9]{8}""")
    private val nrc = Regex("""[0-9A-Za-z]{22}""")
    private val adminNumber = Regex("""[A-Za-z0-9]+(?:[./-][A-Za-z0-9]+){0,5}""")
    private val personal = Regex("""(?:[0-9]{8}|[XYZxyz][0-9]{7})[A-Za-z]|[A-Za-z][0-9]{7}[0-9A-Za-z]""")
    private val date = Regex(
        """[0-9]{1,4}[-./][0-9]{1,2}[-./][0-9]{1,4}|[0-9]{1,2}[-./][0-9]{4}|[0-9]{4}[-./][0-9]{1,2}""",
    )
    private val numberPrefix = Regex("""^(?:N[º°]|NÚMERO|NUMERO|NÚM) (?:DE )?""")

    fun parse(line: String, page: Int): OfficialReference? {
        val match = tagged.matchEntire(line) ?: return null
        val field = field(match.groupValues[1])
        val value = match.groupValues[2]
        val recognized = when (field) {
            null -> false
            OfficialField.CSV -> csv.matches(value) && mixed(value)
            OfficialField.CVE -> cve.matches(value)
            OfficialField.NRC -> nrc.matches(value) && mixed(value)
            OfficialField.REGISTRATION, OfficialField.CASE_NUMBER -> administrative(value)
        }
        return if (recognized && field != null) OfficialReference(field, page, value) else null
    }

    private fun field(label: String): OfficialField? {
        val key = label.trim().uppercase(Locale.ROOT).replace(".", "").replace(numberPrefix, "")
        return when (key) {
            "CSV", "CÓDIGO SEGURO DE VERIFICACIÓN", "CÓDIGO SEGURO DE VERIFICACIÓN (CSV)",
            "CODIGO SEGURO DE VERIFICACION", "CODIGO SEGURO DE VERIFICACION (CSV)" -> OfficialField.CSV
            "CVE", "CÓDIGO DE VERIFICACIÓN ELECTRÓNICA" -> OfficialField.CVE
            "REGISTRO DE ENTRADA", "REGISTRO", "ASIENTO REGISTRAL" -> OfficialField.REGISTRATION
            "EXPEDIENTE", "EXPTE" -> OfficialField.CASE_NUMBER
            "NRC", "REFERENCIA COMPLETO (NRC)" -> OfficialField.NRC
            else -> null
        }
    }

    private fun mixed(value: String): Boolean = value.any { it.isDigit() } && value.any { it.isLetter() }

    private fun administrative(value: String): Boolean =
        value.length >= MIN_REFERENCE && value.count { it.isDigit() } >= MIN_DIGITS &&
            adminNumber.matches(value) && !date.matches(value) && !personal.matches(value) &&
            value.any { !it.isDigit() }

    private const val MIN_REFERENCE = 7
    private const val MIN_DIGITS = 4
}
