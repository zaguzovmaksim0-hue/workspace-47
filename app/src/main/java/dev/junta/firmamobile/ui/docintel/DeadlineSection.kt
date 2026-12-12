package dev.junta.firmamobile.ui.docintel

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.docintel.AdministrativeDeadlines
import dev.junta.firmamobile.docintel.AndalusianCity
import dev.junta.firmamobile.docintel.DeadlineResult
import dev.junta.firmamobile.docintel.DocumentReading
import dev.junta.firmamobile.docintel.JuntaCalendarEdition
import dev.junta.firmamobile.docintel.TermAnchor
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun DeadlineSection(reading: DocumentReading.Summary) {
    val anchor = reading.usableAnchor()
    var open by remember(reading) { mutableStateOf(false) }
    when {
        anchor == null -> DocNotice(R.string.docintel_estimate_blocked, "docintel-blocked")
        open -> Assumptions(reading, anchor)
        else -> OutlinedButton(onClick = { open = true }, modifier = docAction("docintel-estimate-action")) {
            Text(stringResource(R.string.docintel_estimate_action))
        }
    }
}

@Composable
private fun Assumptions(reading: DocumentReading.Summary, anchor: TermAnchor) {
    var form by remember(reading) { mutableStateOf(DeadlineForm()) }
    var result by remember(reading, form) { mutableStateOf<DeadlineResult?>(null) }
    Text(stringResource(R.string.docintel_scope), style = MaterialTheme.typography.titleSmall)
    Consent("docintel-common-rule", R.string.docintel_common_rule, form.commonRule) {
        form = form.copy(commonRule = it)
    }
    CalendarChoice(form) { form = it }
    EffectiveDate(anchor, form) { form = it }

    val inputs = form.inputs(anchor)
    Button(
        enabled = inputs != null,
        onClick = { if (inputs != null) result = AdministrativeDeadlines.estimate(reading, inputs) },
        modifier = docAction("docintel-calculate"),
    ) { Text(stringResource(R.string.docintel_confirm_estimate)) }
    when (val answer = result) {
        null -> Unit
        is DeadlineResult.Estimate -> EstimateAnswer(answer)
        DeadlineResult.Unavailable.UNKNOWN_CALENDAR -> DocNotice(R.string.docintel_calendar_missing, "docintel-gap")
        else -> DocNotice(R.string.docintel_estimate_blocked, "docintel-blocked")
    }
}

@Composable
private fun EffectiveDate(anchor: TermAnchor, form: DeadlineForm, change: (DeadlineForm) -> Unit) {
    val label = when (anchor) {
        TermAnchor.NOTIFICATION -> R.string.docintel_notification
        TermAnchor.PUBLICATION -> R.string.docintel_publication
    }
    Text(stringResource(R.string.docintel_date_warning))
    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(
        value = form.digits,
        onValueChange = { change(form.edited(it)) },
        singleLine = true,
        isError = form.complete && !form.covered,
        supportingText = { Text(stringResource(R.string.docintel_date_prompt)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = docAction("docintel-date"),
    )
    if (form.complete && !form.covered) {
        val error = if (form.date == null) R.string.docintel_date_invalid else R.string.docintel_calendar_missing
        DocNotice(error, "docintel-date-warning")
    }
    Consent("docintel-confirm-date", R.string.docintel_verify_date, form.confirmed, form.covered) {
        change(form.copy(confirmed = it))
    }
}

@Composable
private fun CalendarChoice(form: DeadlineForm, change: (DeadlineForm) -> Unit) {
    val registry = form.channel == FilingChannel.ELECTRONIC
    val counter = form.channel == FilingChannel.COUNTER
    Choice("docintel-registry", R.string.docintel_electronic, registry) {
        change(form.copy(channel = FilingChannel.ELECTRONIC, home = null, office = null))
    }
    Choice("docintel-counter", R.string.docintel_in_person, counter) {
        change(form.copy(channel = FilingChannel.COUNTER))
    }
    if (registry) Text(stringResource(R.string.docintel_registry_basis))
    if (counter) {
        Text(stringResource(R.string.docintel_counter_basis))
        Municipality("residence", R.string.docintel_residence, form.home) { change(form.copy(home = it)) }
        Municipality("authority", R.string.docintel_authority, form.office) { change(form.copy(office = it)) }
        if (form.home == null || form.office == null) Text(stringResource(R.string.docintel_calendar_missing))
    }
}

@Composable
private fun Municipality(
    kind: String,
    @StringRes label: Int,
    selected: AndalusianCity?,
    choose: (AndalusianCity?) -> Unit,
) {
    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
    AndalusianCity.entries.forEach { city ->
        val place = when (city) {
            AndalusianCity.CADIZ -> R.string.docintel_cadiz
            AndalusianCity.JEREZ_DE_LA_FRONTERA -> R.string.docintel_jerez
            AndalusianCity.MALAGA -> R.string.docintel_malaga
            AndalusianCity.SEVILLA -> R.string.docintel_sevilla
        }
        Choice("docintel-$kind-$city", place, city == selected) { choose(city) }
    }
    Choice("docintel-$kind-unknown", R.string.docintel_no_city, selected == null) { choose(null) }
}

@Composable
private fun Choice(tag: String, @StringRes label: Int, chosen: Boolean, onClick: () -> Unit) {
    Row(
        docAction(tag).selectable(chosen, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null)
        Text(stringResource(label), modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Consent(
    tag: String,
    @StringRes label: Int,
    selected: Boolean,
    enabled: Boolean = true,
    checked: (Boolean) -> Unit,
) {
    Row(
        docAction(tag).toggleable(selected, enabled, Role.Checkbox, onValueChange = checked),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = selected, enabled = enabled, onCheckedChange = null)
        Text(stringResource(label), modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun EstimateAnswer(estimate: DeadlineResult.Estimate) {
    val printed = estimate.date.format(DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT))
    Text(
        stringResource(R.string.docintel_estimated_date, printed),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag("docintel-estimate").semantics { liveRegion = LiveRegionMode.Polite },
    )
    Text(stringResource(R.string.docintel_estimate_title))
    Text(stringResource(R.string.docintel_calendar_source), style = MaterialTheme.typography.titleSmall)
    Text(JuntaCalendarEdition.VERSION, style = MaterialTheme.typography.bodySmall)
    ReminderExport(estimate)
}
