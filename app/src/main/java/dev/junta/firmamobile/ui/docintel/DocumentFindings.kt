package dev.junta.firmamobile.ui.docintel

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import dev.junta.firmamobile.R
import dev.junta.firmamobile.docintel.DocumentReading
import dev.junta.firmamobile.docintel.OfficialField
import dev.junta.firmamobile.docintel.OfficialHeading
import dev.junta.firmamobile.docintel.OfficialReference
import dev.junta.firmamobile.docintel.TermUnit

@Composable
internal fun DocumentFindings(reading: DocumentReading.Summary) {
    val partial = reading.omitted || reading.coverage.textPages != reading.coverage.pages
    val note = if (partial) R.string.docintel_incomplete else R.string.docintel_safe_notice
    DocNotice(note, "docintel-reading-scope")
    reading.heading?.let { heading ->
        Text(
            stringResource(R.string.docintel_possible_kind, stringResource(label(heading))),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    if (reading.references.isEmpty() && reading.terms.isEmpty()) Text(stringResource(R.string.docintel_no_fields))
    reading.references.forEach { item ->
        FieldCaption(label(item.field), item.page)
        Text(
            item.value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag("docintel-${item.field}"),
        )
        if (item.field == OfficialField.CSV) SensitiveCopy(item)
    }
    reading.terms.forEach { term ->
        FieldCaption(R.string.docintel_terms, term.page)
        Text(term.phrase, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(explanation(term.unit)))
    }
    if (reading.terms.isNotEmpty()) DeadlineSection(reading)
}

@Composable
private fun FieldCaption(@StringRes title: Int, page: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
    Text(stringResource(R.string.docintel_page, page), style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun label(heading: OfficialHeading): Int = when (heading) {
    OfficialHeading.FILING_RECEIPT -> R.string.docintel_filing
    OfficialHeading.PAYMENT_RECEIPT -> R.string.docintel_payment
    OfficialHeading.REQUIREMENT -> R.string.docintel_requirement
    OfficialHeading.NOTIFICATION -> R.string.docintel_notice
    OfficialHeading.DECISION -> R.string.docintel_decision
    OfficialHeading.CERTIFICATE -> R.string.docintel_certificate
}

@StringRes
private fun label(field: OfficialField): Int = when (field) {
    OfficialField.CSV -> R.string.docintel_csv
    OfficialField.CVE -> R.string.docintel_cve
    OfficialField.REGISTRATION -> R.string.docintel_registration
    OfficialField.CASE_NUMBER -> R.string.docintel_case_reference
    OfficialField.NRC -> R.string.docintel_nrc
}

@StringRes
private fun explanation(unit: TermUnit): Int = when (unit) {
    TermUnit.WORKING_DAYS -> R.string.docintel_business
    TermUnit.CALENDAR_DAYS -> R.string.docintel_calendar
    TermUnit.MONTHS -> R.string.docintel_months
    TermUnit.UNSPECIFIED_DAYS -> R.string.docintel_unit_unknown
}

@Composable
private fun SensitiveCopy(item: OfficialReference) {
    val context = LocalContext.current
    var message by remember(item) { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.docintel_csv_note), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(
        onClick = { message = copyCsv(context, item) },
        modifier = docAction("docintel-copy-csv"),
    ) {
        Text(stringResource(R.string.docintel_copy_csv))
    }
    message?.let { DocNotice(it, "docintel-copy-status") }
}

@StringRes
private fun copyCsv(context: Context, item: OfficialReference): Int = try {
    require(item.field == OfficialField.CSV)
    val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ClipDescription.EXTRA_IS_SENSITIVE
    } else {
        "android.content.extra.IS_SENSITIVE"
    }
    val clip = ClipData.newPlainText("CSV", item.value)
    clip.description.extras = PersistableBundle().apply { putBoolean(flag, true) }
    checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
    R.string.docintel_copied
} catch (_: RuntimeException) {
    R.string.docintel_copy_error
}
