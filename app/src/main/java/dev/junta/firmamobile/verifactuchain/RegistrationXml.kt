package dev.junta.firmamobile.verifactuchain

import java.net.URLEncoder

// https://sede.agenciatributaria.gob.es/Sede/iva/sistemas-informaticos-facturacion-verifactu/informacion-tecnica.html
// SuministroInformacion.xsd, tikeV1.0, retrieved 2026-12-12; RegistroAlta and
// RegistroAnulacion are standalone global elements, NOT in the SuministroLR namespace.
private const val NS = "https://www2.agenciatributaria.gob.es/static_files/common/internet/dep/" +
    "aplicaciones/es/aeat/tike/cont/ws/SuministroInformacion.xsd"
internal const val XML_LIMIT = 16_384

/** All tag names are program constants. All text goes through one escaping boundary. */
private fun StringBuilder.field(tag: String, text: String) {
    append('<').append(tag).append('>')
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
    append("</").append(tag).append('>')
}

private fun StringBuilder.identity(id: InvoiceId, suffix: String = "") {
    field("IDEmisorFactura" + suffix, id.issuerNif)
    field("NumSerieFactura" + suffix, id.serial)
    field("FechaExpedicionFactura" + suffix, id.issued.aeatDate())
}

private fun StringBuilder.person(value: Taxpayer) {
    field("NombreRazon", value.name)
    field("NIF", value.nif)
}

private fun StringBuilder.alta(info: Alta, issuer: Taxpayer) {
    field("NombreRazonEmisor", issuer.name)
    field("TipoFactura", info.type.code)
    field("DescripcionOperacion", info.description)
    if (info.line.macrodato) field("Macrodato", "S")
    info.recipient?.let {
        append("<Destinatarios><IDDestinatario>")
        person(it)
        append("</IDDestinatario></Destinatarios>")
    }
    append("<Desglose><DetalleDesglose>")
    field("Impuesto", "01")
    field("ClaveRegimen", "01")
    field("CalificacionOperacion", "S1")
    field("TipoImpositivo", info.line.rate.percent)
    field("BaseImponibleOimporteNoSujeto", info.line.base.toPlainString())
    field("CuotaRepercutida", info.totals.quota)
    append("</DetalleDesglose></Desglose>")
    field("CuotaTotal", info.totals.quota)
    field("ImporteTotal", info.totals.total)
}

private fun StringBuilder.link(previous: RecordLink?) {
    append("<Encadenamiento>")
    if (previous == null) {
        field("PrimerRegistro", "S")
    } else {
        append("<RegistroAnterior>")
        identity(previous.id)
        field("Huella", previous.huella)
        append("</RegistroAnterior>")
    }
    append("</Encadenamiento>")
}

private fun Boolean.flag() = if (this) "S" else "N"

private fun StringBuilder.system(details: BillingSystem) {
    append("<SistemaInformatico>")
    person(details.producer)
    field("NombreSistemaInformatico", details.name)
    field("IdSistemaInformatico", details.code)
    field("Version", details.version)
    field("NumeroInstalacion", details.installation)
    field("TipoUsoPosibleSoloVerifactu", details.usage.verifactuOnly.flag())
    field("TipoUsoPosibleMultiOT", details.usage.multiCapable.flag())
    field("IndicadorMultiplesOT", details.usage.shared.flag())
    append("</SistemaInformatico>")
}

internal fun registrationXml(record: JournalRecord): String = buildString {
    require(validHuella(record.huella))
    require(record.previous == null || validHuella(record.previous.huella))
    val event = record.event
    val tag = if (event is Alta) "RegistroAlta" else "RegistroAnulacion"
    append('<').append(tag).append(" xmlns=\"").append(NS).append("\">")
    field("IDVersion", "1.0")
    append("<IDFactura>")
    identity(event.id, if (event is Anulacion) "Anulada" else "")
    append("</IDFactura>")
    if (event is Alta) alta(event, record.profile.issuer)
    link(record.previous)
    system(record.profile.system)
    field("FechaHoraHusoGenRegistro", record.generatedAt.aeatTime())
    field("TipoHuella", "01")
    field("Huella", record.huella)
    append("</").append(tag).append('>')
}.also { check(it.toByteArray(Charsets.UTF_8).size <= XML_LIMIT) }

/**
 * AEAT QR 0.5.0 (10/12/2025) §§4–6, production VERI*FACTU payload only, not an image.
 * Opening it discloses the NIF, series, date and amount to AEAT and potentially browser
 * history or a QR reader. Never log, auto-open, preview remotely or share by default.
 */
internal class VerificationQr(invoice: Alta) : FiscalValue() {
    private val id = invoice.id
    private val total = invoice.totals.total

    fun revealUrl(): String {
        return "https://www2.agenciatributaria.gob.es/wlpl/TIKE-CONT/ValidarQR?" +
            "nif=" + encode(id.issuerNif) + "&numserie=" + encode(id.serial) +
            "&fecha=" + encode(id.issued.aeatDate()) + "&importe=" + encode(total)
    }

    // Encode first: a literal plus is already %2B, so only form-encoded spaces are replaced.
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
