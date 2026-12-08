package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
    var runId by remember { mutableIntStateOf(0) }
    var reports by remember(target, runId) { mutableStateOf(emptyList<ConnectivityPhaseReport>()) }
    var result by remember(target, runId) { mutableStateOf<ConnectivityDiagnosticResult?>(null) }
    // Leaving composition (close, navigation or screen disposal) cancels the probe and its sockets.
    LaunchedEffect(target, runId) {
        result = DefaultPortalConnectivityProbe.engine.probe(target) { reports = reports + it }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.connectivity_diagnose)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                target?.let {
                    Text(it.host, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.connectivity_port, it.port))
                }
                if (result == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.connectivity_checking))
                    }
                }
                ConnectivityPhase.entries.forEach { phase ->
                    ConnectivityPhaseRow(phase, reports.firstOrNull { it.phase == phase })
                }
                result?.let { Text(stringResource(connectivityResultText(it))) }
                Text(
                    stringResource(R.string.connectivity_scope),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { runId++ }, enabled = result != null && target != null) {
                Text(stringResource(R.string.connectivity_again))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.connectivity_close)) }
        },
    )
}

@Composable
private fun ConnectivityPhaseRow(phase: ConnectivityPhase, report: ConnectivityPhaseReport?) {
    val status = when {
        report == null -> stringResource(R.string.connectivity_pending)
        report.passed -> stringResource(R.string.connectivity_pass, report.elapsedMs)
        else -> stringResource(R.string.connectivity_fail, report.elapsedMs)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(phase.name, style = MaterialTheme.typography.labelLarge)
        Text(status)
    }
}

private fun connectivityResultText(result: ConnectivityDiagnosticResult): Int = when (result) {
    ConnectivityDiagnosticResult.InvalidTarget -> R.string.connectivity_invalid
    is ConnectivityDiagnosticResult.DnsFailed -> R.string.connectivity_dns_failed
    is ConnectivityDiagnosticResult.TcpTimedOut -> R.string.connectivity_tcp_timeout
    is ConnectivityDiagnosticResult.TcpRefusedOrUnreachable -> R.string.connectivity_tcp_failed
    is ConnectivityDiagnosticResult.TlsFailed -> R.string.connectivity_tls_failed
    is ConnectivityDiagnosticResult.Reachable -> R.string.connectivity_reachable
    ConnectivityDiagnosticResult.Cancelled -> R.string.connectivity_cancelled
}
