package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.junta.firmamobile.R
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.network.ConnectivityPhase
import dev.junta.firmamobile.network.ConnectivityPhaseReport
import dev.junta.firmamobile.network.DefaultPortalConnectivityProbe

@Composable
internal fun BrowserConnectivityDiagnosticsAction(rawUrl: String) {
    val parsed = remember(rawUrl) { ConnectivityDiagnosticTarget.parse(rawUrl) }
    // Changes to paths or tickets at the same origin must not launch another probe.
    val target = remember(parsed?.host, parsed?.port) { parsed }
    var opened by remember(target?.host, target?.port) { mutableStateOf(false) }
    TextButton(
        onClick = { opened = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) {
        Text(stringResource(R.string.connectivity_diagnose))
    }
    if (opened) {
        BrowserConnectivityDiagnosticsSheet(target = target, onClose = { opened = false })
    }
}

@Composable
internal fun BrowserConnectivityDiagnosticsSheet(
    target: ConnectivityDiagnosticTarget?,
    onClose: () -> Unit,
) {
    BrowserConnectivityDiagnosticsSheet(target, DefaultPortalConnectivityProbe.engine::probe, onClose)
}

@Composable
internal fun BrowserConnectivityDiagnosticsSheet(
    target: ConnectivityDiagnosticTarget?,
    probe: suspend (ConnectivityDiagnosticTarget?, (ConnectivityPhaseReport) -> Unit) -> ConnectivityDiagnosticResult,
    onClose: () -> Unit,
) {
    var runId by remember { mutableIntStateOf(0) }
    var reports by remember(target, runId) { mutableStateOf(emptyList<ConnectivityPhaseReport>()) }
    var result by remember(target, runId) { mutableStateOf<ConnectivityDiagnosticResult?>(null) }
    // Leaving composition (close, navigation or screen disposal) cancels the probe and its sockets.
    LaunchedEffect(target, runId) {
        result = probe(target) { reports = reports + it }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.connectivity_diagnose),
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                // Only the review scrolls: neither expanding details nor retrying can displace the actions.
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                        ConnectivitySummaryBody(target, reports, result)
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = { runId++ },
                        enabled = result != null && target != null,
                        modifier = consentActionModifier(),
                    ) {
                        ConsentActionLabel(stringResource(R.string.connectivity_again))
                    }
                    TextButton(onClick = onClose, modifier = consentActionModifier()) {
                        ConsentActionLabel(stringResource(R.string.connectivity_close))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectivitySummaryBody(
    target: ConnectivityDiagnosticTarget?,
    reports: List<ConnectivityPhaseReport>,
    result: ConnectivityDiagnosticResult?,
) {
    val locale = rememberHomeLocalePresentation().locale
    ConnectivitySummary(result)
    target?.let { Text(it.host, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium) }
    Text(
        stringResource(R.string.connectivity_scope),
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodySmall,
    )
    ConnectivityDetails(target, reports, result)
    LocalHealthDoctorAndShareSection(target = target, locale = locale)
}

@Composable
private fun ConnectivitySummary(result: ConnectivityDiagnosticResult?) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .testTag("connectivity-summary-status")
            .semantics(mergeDescendants = true) {
                // Only terminal copy is announced; phase reports never enter this live region.
                if (result != null) liveRegion = LiveRegionMode.Polite
            },
    ) {
        if (result == null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.connectivity_checking), modifier = Modifier.weight(1f).fillMaxWidth())
            }
        } else {
            Text(stringResource(connectivityResultText(result)), modifier = Modifier.fillMaxWidth())
            if (result == ConnectivityDiagnosticResult.InvalidTarget) {
                Text(stringResource(R.string.wave19_connectivity_invalid_advice), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ConnectivityDetails(
    target: ConnectivityDiagnosticTarget?,
    reports: List<ConnectivityPhaseReport>,
    result: ConnectivityDiagnosticResult?,
) {
    var expanded by remember(target) { mutableStateOf(false) }
    val disclosureState = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            stateDescription = disclosureState
        },
    ) {
        ConsentActionLabel(stringResource(
            if (expanded) R.string.wave19_connectivity_hide else R.string.wave19_connectivity_show,
        ))
    }
    if (expanded) {
        target?.let {
            Text(stringResource(R.string.connectivity_port, it.port), Modifier.fillMaxWidth())
        }
        ConnectivityPhase.entries.forEach { phase ->
            ConnectivityPhaseRow(phase, reports.firstOrNull { it.phase == phase }, result)
        }
    }
}

@Composable
private fun ConnectivityPhaseRow(
    phase: ConnectivityPhase,
    report: ConnectivityPhaseReport?,
    result: ConnectivityDiagnosticResult?,
) {
    val statusId = connectivityPhaseStatus(report, result)
    val status = if (report == null) stringResource(statusId) else stringResource(statusId, report.elapsedMs)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(connectivityPhaseLabel(phase), phase.name),
            modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge)
        Text(status, modifier = Modifier.fillMaxWidth(), softWrap = true)
    }
}

internal fun connectivityPhaseStatus(
    report: ConnectivityPhaseReport?,
    result: ConnectivityDiagnosticResult?,
): Int = when {
    report == null && result != null -> R.string.wave19_connectivity_not_checked
    report == null -> R.string.connectivity_pending
    report.passed -> R.string.connectivity_pass
    else -> R.string.connectivity_fail
}

internal fun connectivityPhaseLabel(phase: ConnectivityPhase): Int = when (phase) {
    ConnectivityPhase.DNS -> R.string.wave19_connectivity_phase_dns
    ConnectivityPhase.TCP -> R.string.wave19_connectivity_phase_tcp
    ConnectivityPhase.TLS -> R.string.wave19_connectivity_phase_tls
}

internal fun connectivityResultText(result: ConnectivityDiagnosticResult): Int = when (result) {
    ConnectivityDiagnosticResult.InvalidTarget -> R.string.connectivity_invalid
    is ConnectivityDiagnosticResult.DnsFailed -> R.string.wave19_connectivity_dns_advice
    is ConnectivityDiagnosticResult.TcpTimedOut -> R.string.wave19_connectivity_timeout_advice
    is ConnectivityDiagnosticResult.TcpRefusedOrUnreachable -> R.string.wave19_connectivity_tcp_advice
    is ConnectivityDiagnosticResult.TlsFailed -> R.string.wave19_connectivity_tls_advice
    is ConnectivityDiagnosticResult.Reachable -> R.string.connectivity_reachable
    ConnectivityDiagnosticResult.Cancelled -> R.string.wave19_connectivity_cancelled_advice
}
