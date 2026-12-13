package dev.junta.firmamobile.paperqr

import dev.junta.firmamobile.spainid.SpainIdCheck
import dev.junta.firmamobile.spainid.SpainIdKind
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLDecoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

private const val MAX_SYMBOL_CHARS = 1024
private const val TAX_ORIGIN = "https://www2.agenciatributaria.gob.es/"
private const val DGT_FINE_PAGE = "https://sede.dgt.gob.es/es/multas/pago-de-multas/"
private val clavePages = setOf(
    "https://clave.gob.es/content/clave/es/clave-movil/uso-clave-movil.html",
    "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen",
    "https://pasarela.clave.gob.es/Proxy2/ServiceProvider",
)

// DGT §1: https://www.dgt.es/comunicacion/noticias/20251020-alerta-los-ciberdelincuentes-no-descansan
// Cl@ve: https://clave.gob.es/content/clave/es/clave-movil/uso-clave-movil.html
// A fine is NOT a tasa; a login challenge belongs in the official Cl@ve app, not a paper reader.
private val fineWarning = PaperReading.Blocked(PaperWarning.DGT_FINE_NOT_PAYABLE_BY_QR)
private val claveWarning = PaperReading.Blocked(PaperWarning.USE_OFFICIAL_CLAVE_APP)
private val unsupported = PaperReading.Blocked(PaperWarning.UNSUPPORTED_LINK)

/** Inspect one scanner result offline. Reject, never truncate, fold Unicode, follow links or parse prose. */
internal fun inspectPaperCode(text: String, source: PaperSource = PaperSource.UNSPECIFIED): PaperReading = when {
    text.length > MAX_SYMBOL_CHARS || text.any { it !in ' '..'~' } -> PaperReading.Blocked(PaperWarning.UNSAFE_INPUT)
    text.isBlank() -> PaperReading.Unknown
    source == PaperSource.DGT_FINE_QR -> fineWarning
    source == PaperSource.CLAVE_AUTH_QR -> claveWarning
    source == PaperSource.UNSPECIFIED -> identifySymbol(text)
    else -> readReference(text, source)
}

private fun identifySymbol(text: String): PaperReading {
    val endpoint = text.substringBefore('?')
    return when {
        endpoint in clavePages -> claveWarning
        endpoint == DGT_FINE_PAGE -> fineWarning
        text.startsWith(TAX_ORIGIN, ignoreCase = true) -> readTaxQr(text.drop(TAX_ORIGIN.length))
        text.startsWith("CSV:") -> readReference(text.substringAfter(':').trimStart(' '), PaperSource.DOCUMENT_CSV)
        text.startsWith("NRC:") -> readReference(text.substringAfter(':').trimStart(' '), PaperSource.AEAT_NRC)
        else -> readReference(text, PaperSource.UNSPECIFIED)
    }
}

// DGT: https://sede.dgt.gob.es/es/otros-tramites/compra-y-actualizacion-de-tasas/ (12-digit fee label).
private val feeBarcode = Regex("[0-9]{12}")

// AEAT Cotejo de documentos mediante CSV (16), SEPE Verificación de documentos mediante código seguro
// (33), HAP/550/2014 art. 6 (3 + 32 hex, also as printed in eight groups). Never guess the issuer.
private val paperCsv = Regex("[A-Za-z0-9]{16}|[A-Za-z0-9]{33}|[A-Z0-9]{3}(?:[a-fA-F0-9]{32}|(?:-[a-fA-F0-9]{4}){8})")

// BOE-A-2019-16089 art. 4: opaque OIP shape, not a CRC or validity check.
private val budgetCsv = Regex("OIP_[A-Z2-7]{1,19}9[A-Z2-7]{4,22}[A-Z2-7]{3}[A-Z2-79]")
private const val BUDGET_CSV_SIZE = 32

private fun isCsv(text: String) =
    paperCsv.matches(text) || (text.length == BUDGET_CSV_SIZE && budgetCsv.matches(text))

// BOE-A-2007-13223 art. 4 and annex XII. The encrypted suffix is opaque, not a recoverable amount.
private val nrcShape = Regex("[0-9]{12}[0-9A-HJ-NP-TV-Z][A-Z0-9]{9}")

private fun readReference(value: String, source: PaperSource): PaperReading {
    if (value.any { it in ":/\\.%@?#" }) return unsupported
    val kind = when {
        source == PaperSource.DGT_FEE_BARCODE && feeBarcode.matches(value) -> ReferenceKind.DGT_FEE
        source == PaperSource.DOCUMENT_CSV && isCsv(value) -> ReferenceKind.DOCUMENT_CSV
        source == PaperSource.AEAT_NRC && nrcShape.matches(value) -> ReferenceKind.AEAT_NRC
        else -> null
    }
    return if (kind == null) PaperReading.Unknown else PaperReading.Reference(kind, value)
}

// AEAT, 10/12/2025, §§4–7, v0.5.0. PDF under www.agenciatributaria.es:
// /static_files/AEAT_Desarrolladores/EEDD/IVA/VERI-FACTU/DetalleEspecificacTecnCodigoQRfactura.pdf
// Only production invoice QR fields, not the test host, JSON API or subsequent service parameters.
private const val VERIFY = "wlpl/TIKE-CONT/ValidarQR"
private val fields = setOf("nif", "numserie", "fecha", "importe")
private val invalidInvoice = PaperReading.Blocked(PaperWarning.INVALID_INVOICE)
private val issuerProfile = listOf(SpainIdKind.DNI, SpainIdKind.NIE, SpainIdKind.ENTITY_NIF)
private val rawNif = Regex("[A-Z0-9]{9}")
private val rawDate = Regex("[0-9]{2}-[0-9]{2}-[0-9]{4}")
private val dateFormat = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
private val amount = Regex("-?[0-9]{1,12}(?:[.][0-9]{1,2})?")

/** Called only after the exact HTTPS authority and its terminating slash have matched. */
private fun readTaxQr(pathAndQuery: String): PaperReading {
    val system = when (pathAndQuery.substringBefore('?')) {
        VERIFY -> InvoiceSystem.VERI_FACTU
        VERIFY + "NoVerifactu" -> InvoiceSystem.NO_VERI_FACTU
        else -> return PaperReading.Blocked(PaperWarning.UNSUPPORTED_LINK)
    }
    val query = pathAndQuery.substringAfter('?', "")
    val parts = query.split('&', limit = fields.size + 1)
    val values = parts.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    // Both count and exact key set are required; associate must never silently accept duplicates.
    return if (parts.size == fields.size && values.keys == fields) invoice(system, values) else invalidInvoice
}

private fun invoice(system: InvoiceSystem, values: Map<String, String>): PaperReading {
    val nif = values.getValue("nif")
    if (!rawNif.matches(nif) || issuerProfile.none { it.check(nif) is SpainIdCheck.ChecksumMatch }) {
        return invalidInvoice
    }
    val total = values.getValue("importe")
    val issued = parseDate(values.getValue("fecha"))
    val serial = decodeSerial(values.getValue("numserie"))
    return if (serial != null && issued != null && amount.matches(total)) {
        PaperReading.Invoice(system, nif, serial, issued, BigDecimal(total).setScale(2, RoundingMode.HALF_UP))
    } else {
        invalidInvoice
    }
}

private fun parseDate(raw: String): LocalDate? {
    if (!rawDate.matches(raw)) return null
    return try {
        LocalDate.parse(raw, dateFormat).takeIf { it.year > 0 }
    } catch (_: DateTimeParseException) {
        null
    }
}

// AEAT Validaciones y errores v1.2.2 §3.1.3.1. Printable ASCII after one strict decoding step.
// A form-style '+' is ambiguous in a query; require %2B for a literal plus, %20 for a space.
private val encodedSerial = Regex("(?:[A-Za-z0-9_/.*~-]|%[0-9a-fA-F]{2}){1,60}")
private val ambiguousSerial = Regex("""%[a-fA-F0-9]{2}|//|\\|^[A-Za-z][A-Za-z0-9+.-]*:""")

private fun decodeSerial(raw: String): String? {
    if (!encodedSerial.matches(raw)) return null
    val serial = URLDecoder.decode(raw, "UTF-8")
    val printable = serial.all { it in ' '..'~' && it !in "\"'<>=" }
    return serial.takeIf { printable && it == it.trim() && !ambiguousSerial.containsMatchIn(it) }
}
