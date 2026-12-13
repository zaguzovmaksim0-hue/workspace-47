package dev.junta.firmamobile.supportbundle

import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind

// Fixed schema: the only quoted variable values are closed enum names, never input strings.
internal fun SupportSummary.renderJson() = buildString {
    append("""{"schemaVersion":1""")
    androidApi?.let { append(""","androidApi":$it""") }
    operations?.joinTo(this, separator = ",", prefix = ""","localOperations":[""", postfix = "]") { row ->
        """{"kind":"${row.kind.name}","outcome":"${row.outcome.name}","count":${row.count}}"""
    }
    when (val data = browser) {
        is BrowserSummary.Counts -> {
            data.events.entries.joinTo(this, separator = ",", prefix = ""","browserEvents":{""", postfix = "}") {
                """"${it.key.name}":${it.value}"""
            }
            append(""","omittedRecords":${data.omittedRecords}""")
        }
        BrowserSummary.OverBudget -> append(""","diagnosticsOmitted":true""")
        null -> Unit
    }
    append("}\n")
}

internal fun SupportSummary.renderMarkdown() = buildString {
    appendLine("# Firma Mobile · Informe de soporte")
    androidApi?.let { appendLine("\n- API de Android: $it") }
    operations?.let { rows ->
        appendLine("\n## Operaciones locales\n")
        appendLine("El resultado local no confirma la entrega al portal.\n")
        if (rows.isEmpty()) appendLine("Sin operaciones registradas.")
        for (row in rows) {
            appendLine("- ${row.kind.label()}: ${row.outcome.label()} (${row.count})")
        }
    }
    when (val data = browser) {
        is BrowserSummary.Counts -> {
            appendLine("\n## Navegador\n")
            data.events.forEach { (signal, count) -> appendLine("- ${signal.description} ($count)") }
            appendLine("- Registros omitidos: ${data.omittedRecords}")
        }
        BrowserSummary.OverBudget -> appendLine("\nSe omitió el registro del navegador por su tamaño.")
        null -> Unit
    }
}

private fun OperationKind.label() = when (this) {
    OperationKind.SIGN -> "Firma"
    OperationKind.COSIGN -> "Cofirma"
    OperationKind.COUNTERSIGN -> "Contrafirma"
    OperationKind.BATCH -> "Firma por lotes"
    OperationKind.VERIFY -> "Verificación"
    OperationKind.IDENTIFY -> "Identificación"
}

private fun LocalOutcome.label() = when (this) {
    LocalOutcome.COMPLETED -> "finalización local"
    LocalOutcome.CANCELLED -> "cancelación"
    LocalOutcome.FAILED -> "fallo"
}
