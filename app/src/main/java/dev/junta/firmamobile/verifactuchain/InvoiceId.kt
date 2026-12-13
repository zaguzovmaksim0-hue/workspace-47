package dev.junta.firmamobile.verifactuchain

import java.time.LocalDate

/** Fiscal fields must not leak through generated data-class or collection diagnostics. */
internal abstract class FiscalValue {
    final override fun toString() = "[fiscal data redacted]"
}

private const val NIF_SIZE = 9

// Ministerio del Interior, Cálculo del dígito de control del NIF/NIE.
private val personalNif = Regex("[0-9XYZ][0-9]{7}[A-Z]")
private const val PERSONAL_CONTROL = "TRWAGMYFPDXBNJZSQVHLCKE"

private fun personalControl(value: String): Char {
    val foreign = "XYZ".indexOf(value.first())
    val digits = if (foreign < 0) value.dropLast(1) else foreign.toString() + value.drop(1).dropLast(1)
    return PERSONAL_CONTROL[digits.toInt() % PERSONAL_CONTROL.length]
}

// EHA/451/2008 arts. 2–5. Control types and weights as in Eustat, pp. 23–24:
// https://es.eustat.eus/documentos/datos/CT_fusion_cas.pdf
private const val LETTER_ENTITIES = "NPQRSW"
private const val ENTITY_LETTERS = "JABCDEFGHI"
private const val RADIX = 10
private val entityNif = Regex("[ABCDEFGHJUV$LETTER_ENTITIES][0-9]{7}[0-9A-J]")

private fun entityControl(value: String): Char {
    var sum = 0
    for (index in 1 until value.lastIndex) {
        val digit = value[index].digitToInt()
        val weighted = if (index % 2 == 0) digit else digit * 2
        sum += weighted / RADIX + weighted % RADIX
    }
    val check = (RADIX - sum % RADIX) % RADIX
    return if (value.first() in LETTER_ENTITIES) ENTITY_LETTERS[check] else check.digitToChar()
}

// Strict domestic identifier syntax and checksum, not proof of registration or invoice eligibility.
private fun requireSpanishNif(value: String) {
    require(value.length == NIF_SIZE)
    val expected = when {
        personalNif.matches(value) -> personalControl(value)
        entityNif.matches(value) -> entityControl(value)
        else -> throw IllegalArgumentException("Unsupported NIF format")
    }
    require(value.last() == expected)
}

// AEAT Validaciones y errores 1.2.2 (08/04/2026), §3.1.3.1.
// Reject ambiguous edge spaces, rather than changing the printed invoice identifier.
private const val SERIAL_LIMIT = 60
private const val FORBIDDEN = "\"'<>="

internal data class InvoiceId(val issuerNif: String, val serial: String, val issued: LocalDate) : FiscalValue() {
    init {
        requireSpanishNif(issuerNif)
        require(serial.length in 1..SERIAL_LIMIT && serial == serial.trim())
        require(serial.all { it in ' '..'~' && it !in FORBIDDEN })
    }
}

internal enum class InvoiceType(val code: String) { F1("F1"), F2("F2") }

// Single-line XML text subset. No controls, ill-formed UTF-16, bidi overrides or hidden line breaks.
private val printable = Regex("""[\p{L}\p{N}\p{M}\p{P}\p{S} ]+""")

internal fun requireText(value: String, limit: Int) {
    require(value.length in 1..limit && value.trim() == value && printable.matches(value))
    require(value.any { it.isLetterOrDigit() })
}

private const val NAME_LIMIT = 120

internal data class Taxpayer(val nif: String, val name: String) : FiscalValue() {
    init {
        requireSpanishNif(nif)
        requireText(name, NAME_LIMIT)
    }
}
