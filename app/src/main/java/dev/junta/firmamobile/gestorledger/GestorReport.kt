package dev.junta.firmamobile.gestorledger

import java.util.Collections

/** Detached snapshot for one profile. Exports are sensitive; only an explicit caller decides where they go. */
internal class GestorReport(private val profileId: String, selected: List<FiledProcedure>) {
    val entries: List<FiledProcedure>

    init {
        checkProfile(profileId)
        require(selected.size <= GestorLedger.MAX_ENTRIES)
        entries = Collections.unmodifiableList(ArrayList(selected))
        require(entries.all { it.key.profileId == profileId })
    }

    /** UTF-8 JSON without a BOM. Fixed scale decimal strings preserve cents; missing values are null. */
    fun toJsonUtf8(): ByteArray = buildString {
        append("{\"schemaVersion\":1,\"profileId\":")
        appendJsonString(profileId)
        append(",\"entries\":[")
        entries.forEachIndexed { index, entry ->
            if (index > 0) append(',')
            append('{')
            entry.fields().forEachIndexed { column, field ->
                if (column > 0) append(',')
                appendJsonString(COLUMNS[column])
                append(':')
                if (field == null) append("null") else appendJsonString(field)
            }
            append('}')
        }
        append("]}\n")
    }.toByteArray(Charsets.UTF_8)

    /**
     * Spreadsheet view: UTF-8 BOM, comma delimiter, quoted fields and CRLF records. Risky cells
     * receive a literal apostrophe, including signed credits. Use JSON for exact machine interchange;
     * re-saving in a spreadsheet can drop text guards. Import reference and verification codes as text.
     */
    fun toCsvUtf8(): ByteArray = buildString {
        append('\uFEFF')
        appendRow("Perfil", SPANISH_HEADERS)
        entries.forEach { appendRow(profileId, it.fields(it.status.spanish)) }
    }.toByteArray(Charsets.UTF_8)

    override fun toString(): String = "GestorReport(redacted)"
}

private val COLUMNS = listOf(
    "reference", "submittedAt", "authority", "procedure", "status", "amountEur", "verificationCode",
)

private val SPANISH_HEADERS = listOf(
    "Referencia", "Presentación (UTC)", "Organismo", "Trámite", "Estado", "Importe (EUR)",
    "Código seguro de verificación",
)

private fun FiledProcedure.fields(statusText: String = status.name): List<String?> = listOf(
    key.reference, submittedAt.toString(), authority, procedure, statusText, decimalEuros(), verificationCode,
)

// FiledProcedure rejects other C0 controls and unpaired surrogates before either export can run.
private fun StringBuilder.appendJsonString(text: String) {
    append('"')
    for (char in text) {
        when (char) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\r' -> append("\\r")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            else -> append(char)
        }
    }
    append('"')
}

private fun StringBuilder.appendRow(profile: String, fields: List<String?>) {
    appendCell(profile)
    for (field in fields) {
        append(',')
        appendCell(field.orEmpty())
    }
    append("\r\n")
}

private const val FORMULA_PREFIXES = "=+-@\t\r\n＝＋－＠﹦﹢﹣﹫−"

private fun StringBuilder.appendCell(text: String) {
    // Spreadsheet importers may ignore whitespace or invisible markers before a formula.
    val first = text.firstOrNull {
        it in "\t\r\n" || (!it.isWhitespace() && it.category != CharCategory.FORMAT)
    }
    append('"')
    if (first != null && first in FORMULA_PREFIXES) append('\'')
    append(text.replace("\"", "\"\""))
    append('"')
}
