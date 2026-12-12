package dev.junta.firmamobile.verifactuchain

import java.time.LocalDate

/** Fiscal fields must not leak through generated data-class or collection diagnostics. */
internal abstract class FiscalValue {
    final override fun toString() = "[fiscal data redacted]"
}

// Ministerio del Interior, Cálculo del dígito de control del NIF/NIE. This profile only
// supports natural persons with ordinary DNI/NIE; a checksum is not a census check.
private val personalNif = Regex("[0-9XYZ][0-9]{7}[A-Z]")
private const val CONTROL = "TRWAGMYFPDXBNJZSQVHLCKE"
private const val NIF_SIZE = 9

private fun requirePersonalNif(value: String) {
    require(value.length == NIF_SIZE && personalNif.matches(value))
    val foreign = "XYZ".indexOf(value.first())
    val digits = if (foreign < 0) value.dropLast(1) else foreign.toString() + value.drop(1).dropLast(1)
    require(CONTROL[digits.toInt() % CONTROL.length] == value.last())
}

// AEAT Validaciones y errores 1.2.2 (08/04/2026), §3.1.3.1.
// Reject ambiguous edge spaces, rather than changing the printed invoice identifier.
private const val SERIAL_LIMIT = 60
private const val FORBIDDEN = "\"'<>="

internal data class InvoiceId(val issuerNif: String, val serial: String, val issued: LocalDate) : FiscalValue() {
    init {
        requirePersonalNif(issuerNif)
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
        requirePersonalNif(nif)
        requireText(name, NAME_LIMIT)
    }
}
