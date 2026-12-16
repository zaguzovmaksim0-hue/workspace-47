package dev.junta.firmamobile.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.firstsign.Action
import dev.junta.firmamobile.firstsign.Check
import dev.junta.firmamobile.firstsign.FirstSign
import dev.junta.firmamobile.firstsign.PracticePage
import dev.junta.firmamobile.firstsign.Step
import dev.junta.firmamobile.ui.primaryLocale
import dev.junta.firmamobile.ui.theme.Firma
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FirstSignaturePractice() {
    val session = remember { FirstSign() }
    var current by remember { mutableStateOf(session.page) }
    var busy by remember { mutableStateOf(false) }
    val page = current
    val scope = rememberCoroutineScope()
    val locale = primaryLocale(LocalConfiguration.current)
    val respond: (Action) -> Unit = { action ->
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    current = withContext(Dispatchers.Default) { session.submit(page, action) }
                } finally {
                    busy = false
                }
            }
        }
    }
    Text(
        stringResource(R.string.v15_cert_step, page.step.ordinal + 1, Step.entries.size, page.step.title.text(locale)),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleMedium,
        color = Firma.accentText,
    )
    Text(page.prompt.text(locale), Modifier.maintenanceNote())
    page.document?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    page.advice?.let { Text(it.text(locale), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    page.answers.forEach { answer ->
        OutlinedButton({ respond(answer) }, actionLine.testTag("v15-lesson-${answer.name}"), enabled = !busy) {
            Text(answer.label.text(locale))
        }
    }
    page.routes.forEach { route ->
        OutlinedButton({ respond(route) }, actionLine.testTag("v15-lesson-${route.name}"), enabled = !busy) {
            Text("${route.office}\n${route.host}")
        }
    }
    page.confirmation?.let {
        Button(
            { respond(Action.SignSample) }, actionLine.testTag("v15-sample"),
            enabled = !busy, colors = maintenanceButtonColors(),
        ) {
            Text(it.text(locale))
        }
    }
    if (page.step == Step.CHECKLIST) Checklist(page, respond)
    if (page.step != Step.CERTIFICATE) {
        TextButton({ respond(Action.Back) }, actionLine, enabled = !busy) {
            Text(stringResource(R.string.v15_cert_previous))
        }
    }
}

@Composable
private fun Checklist(page: PracticePage, respond: (Action) -> Unit) {
    val locale = primaryLocale(LocalConfiguration.current)
    for (check in Check.entries) {
        Row(
            actionLine.toggleable(page.isChecked(check), role = Role.Checkbox) { respond(Action.Mark(check, it)) },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(page.isChecked(check), onCheckedChange = null)
            Text(check.label.text(locale))
        }
    }
    TextButton({ respond(Action.Restart) }, actionLine) { Text(stringResource(R.string.v15_cert_restart)) }
}
