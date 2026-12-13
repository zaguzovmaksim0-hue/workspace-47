package dev.junta.firmamobile.supportbundle

import dev.junta.firmamobile.piishield.PiiReview
import dev.junta.firmamobile.piishield.PiiShield
import java.util.EnumMap
import java.util.Locale

// Intentionally not all DiagnosticEventCode entries: no page visits or successful requests.
internal enum class BrowserSignal(val description: String) {
    NETWORK_ERROR("Error de red"),
    SSL_ERROR_CANCELLED("Conexión cancelada por un problema de certificado"),
    BLANK_DOCUMENT("Página en blanco"),
    NAVIGATION_BLOCKED("Navegación bloqueada"),
    SAFE_BROWSING_BLOCKED("Página bloqueada por protección de navegación"),
    WEB_MESSAGE_REJECTED("Mensaje de la página rechazado"),
    WEB_MESSAGE_FEATURE_UNAVAILABLE("Mensajes de la página no disponibles"),
    DOCUMENT_START_SCRIPT_UNAVAILABLE("Inicio de la página no disponible"),
    POPUP_CLEANUP_FAILED("No se pudo cerrar una ventana emergente"),
    PROTOCOL_CORRELATION_REJECTED("La respuesta no correspondía a la solicitud"),
}

internal sealed interface BrowserSummary {
    data object OverBudget : BrowserSummary
    class Counts(val events: Map<BrowserSignal, Int>, val omittedRecords: Int) : BrowserSummary
}

// Do not publish a misleading prefix when the input batch exceeds the overall budget.
internal fun summarizeBrowser(records: List<String>): BrowserSummary {
    if (records.size > SupportBundle.MAX_RECORDS ||
        records.sumOf { it.length.toLong() } > SupportBundle.MAX_TOTAL_UNITS
    ) {
        return BrowserSummary.OverBudget
    }
    val events = EnumMap<BrowserSignal, Int>(BrowserSignal::class.java)
    var omitted = 0
    for (record in records) {
        val signal = reportableSignal(record)
        if (signal == null) omitted++ else events[signal] = (events[signal] ?: 0) + 1
    }
    return BrowserSummary.Counts(events, omitted)
}

private val header = Regex("""^(?:timestamp=[0-9T:.Z+-]{20,35} )?event=([A-Z_]{1,48})(?= |\z)""")
private val signals = BrowserSignal.entries.associateBy { it.name }

private fun reportableSignal(record: String): BrowserSignal? {
    if (record.length > SupportBundle.MAX_RECORD_UNITS || record.any { it !in ' '..'~' }) return null
    return header.matchAt(record, 0)?.let { match ->
        signals[match.groupValues[1]]?.takeUnless {
            record.indexOf(" event=", match.range.last + 1) >= 0 || sensitive(record)
        }
    }
}

// Conservative NRC shape, not payment validation. Secret hints are an extra discard filter,
// not proof that an arbitrary line is anonymous. Even an undetected value has no output path.
private val paymentReference = Regex("[0-9]{12}[0-9A-Za-z]{10}")
private val credentialHints = listOf(
    "authorization", "bearer ", "cookie", "token", "secret", "password", "passwd", "private key",
    "api-key", "api_key", "apikey", "sessionid", "session_id", "pin=", "jwt", "jwk", "eyj",
)

private fun sensitive(record: String): Boolean {
    val folded = record.lowercase(Locale.ROOT)
    if (credentialHints.any { it in folded } || paymentReference.containsMatchIn(record)) return true
    val review = PiiShield.inspect(record) as? PiiReview.Complete
    // Discard the entire observation on a match or an incomplete scan. Never export maskedPreview.
    return review == null || review.findings.isNotEmpty()
}
