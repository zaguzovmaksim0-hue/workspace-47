package dev.junta.firmamobile.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.devicecheck.NfcStatus
import dev.junta.firmamobile.devicecheck.Signal
import dev.junta.firmamobile.diagnostics.AfirmaHandlerState
import dev.junta.firmamobile.diagnostics.HealthDoctor
import dev.junta.firmamobile.diagnostics.examineDevice
import dev.junta.firmamobile.ui.dnie.DnieCertificateEntry
import dev.junta.firmamobile.ui.openNotificationSettings
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DeviceReview() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val findings by produceState<Result<HealthDoctor>?>(null, revision) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { examineDevice(context.applicationContext) } }
    }
    if (findings == null) Text(stringResource(R.string.v15_cert_working))
    findings?.getOrNull()?.let { report ->
        DeviceFindings(report)
        if (report.links != AfirmaHandlerState.DEFAULT) {
            TextButton(
                onClick = {
                    val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", context.packageName, null))
                    failed = runCatching { context.startActivity(settings) }.isFailure
                },
                modifier = actionLine,
            ) { Text(stringResource(R.string.v15_cert_manage_links)) }
        }
        TextButton({ failed = !openNotificationSettings(context) }, actionLine) {
            Text(stringResource(R.string.v15_cert_manage_notifications))
        }
        DnieCertificateEntry()
    }
    if (failed || findings?.isFailure == true) Text(stringResource(R.string.v15_cert_unavailable))
    TextButton({ failed = false; revision++ }, actionLine) { Text(stringResource(R.string.v15_cert_refresh)) }
}

@Composable
private fun DeviceFindings(report: HealthDoctor) {
    val hardware = when (report.hardware) {
        Signal.YES -> R.string.v15_cert_yes
        Signal.NO -> R.string.v15_cert_no
        Signal.UNKNOWN -> R.string.v15_cert_unknown
    }
    val links = when (report.links) {
        AfirmaHandlerState.DEFAULT -> R.string.v15_cert_links_ready
        AfirmaHandlerState.ASK -> R.string.v15_cert_links_ask
        else -> R.string.v15_cert_links_unknown
    }
    val notices = when (report.notices) {
        true -> R.string.v15_cert_yes
        false -> R.string.v15_cert_no
        null -> R.string.v15_cert_unknown
    }
    val browser = report.browserVersion ?: stringResource(R.string.v15_cert_unknown)
    Column(Modifier.maintenanceNote(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v15_cert_browser, browser))
        HorizontalDivider(color = JuntaHairline)
        Text(stringResource(R.string.v15_cert_nfc, stringResource(report.nfc.summary())))
        HorizontalDivider(color = JuntaHairline)
        Text(stringResource(R.string.v15_cert_hardware, stringResource(hardware)))
        HorizontalDivider(color = JuntaHairline)
        Text(stringResource(R.string.v15_cert_notifications, stringResource(notices)))
        HorizontalDivider(color = JuntaHairline)
        Text(stringResource(links))
    }
    Text(stringResource(R.string.v15_cert_doctor_scope), color = JuntaMutedInk)
}

private fun NfcStatus.summary() = when (this) {
    NfcStatus.ENABLED -> R.string.v15_cert_yes
    NfcStatus.DISABLED -> R.string.v15_cert_nfc_disabled
    NfcStatus.UNSUPPORTED, NfcStatus.NO_APP_ACCESS -> R.string.v15_cert_no
    NfcStatus.UNKNOWN -> R.string.v15_cert_unknown
}
