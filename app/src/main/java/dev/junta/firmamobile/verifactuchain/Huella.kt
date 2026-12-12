package dev.junta.firmamobile.verifactuchain

import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val date = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)
private val instant = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx", Locale.ROOT)
private val sha256Upper = Regex("[0-9A-F]{64}")
private val amount = Regex("[0-9]{1,12}\\.[0-9]{1,2}")
private const val LAST_YEAR = 9999
private const val SECONDS_PER_MINUTE = 60

internal fun validHuella(value: String): Boolean = sha256Upper.matches(value)

internal fun LocalDate.aeatDate(): String {
    require(year in 1..LAST_YEAR)
    return format(date)
}

internal fun OffsetDateTime.aeatTime(): String {
    require(nano == 0 && year in 1..LAST_YEAR && offset.totalSeconds % SECONDS_PER_MINUTE == 0)
    return format(instant)
}

internal data class HuellaTotals(val type: InvoiceType, val quota: String, val total: String) : FiscalValue() {
    init {
        require(amount.matches(quota) && amount.matches(total))
    }
}

/**
 * AEAT, Huella 0.1.2 (27/08/2024), §§3,5,6; Orden HAC/1177/2024 art. 13.
 * Low-level algorithm, not invoice validation. Null totals mean anulación; null previous
 * still emits Huella=. Hash the raw field values, not XML escapes or URL encoding.
 * Keep the exact decimal lexemes from the XML (our writer always emits two places).
 */
internal fun huella(id: InvoiceId, at: OffsetDateTime, previous: String?, totals: HuellaTotals?): String {
    require(previous == null || validHuella(previous))
    val suffix = if (totals == null) "Anulada" else ""
    val input = buildString {
        append("IDEmisorFactura").append(suffix).append('=').append(id.issuerNif)
        append("&NumSerieFactura").append(suffix).append('=').append(id.serial.trim(' '))
        append("&FechaExpedicionFactura").append(suffix).append('=').append(id.issued.aeatDate())
        if (totals != null) {
            append("&TipoFactura=").append(totals.type.code)
            append("&CuotaTotal=").append(totals.quota)
            append("&ImporteTotal=").append(totals.total)
        }
        append("&Huella=").append(previous.orEmpty())
        append("&FechaHoraHusoGenRegistro=").append(at.aeatTime())
    }
    return MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        .toHexString(HexFormat.UpperCase)
}
