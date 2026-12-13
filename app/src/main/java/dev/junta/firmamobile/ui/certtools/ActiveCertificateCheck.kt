package dev.junta.firmamobile.ui.certtools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.HealthReader
import dev.junta.firmamobile.certificate.radar.HolderNotice
import dev.junta.firmamobile.certificate.radar.RenewalNotice
import dev.junta.firmamobile.certificate.radar.evaluateCertificateRenewalRadar
import dev.junta.firmamobile.certhealth.ClientAuth
import dev.junta.firmamobile.certhealth.EndCertificate
import dev.junta.firmamobile.certhealth.PathCheck
import dev.junta.firmamobile.certhealth.UsageFlag
import dev.junta.firmamobile.errordecoder.Issue
import dev.junta.firmamobile.ui.primaryLocale
import dev.junta.firmamobile.voicesummary.VoiceSummary
import java.time.Instant
import kotlinx.coroutines.launch

private const val HOLDER_LIMIT = 16

@Composable
internal fun ActiveCertificateCheck(summary: CertificateSummary, now: Instant) {
    val app = LocalContext.current.applicationContext as? JuntaFirmaApplication
    val reader = remember(app, summary) { app?.let { HealthReader(it.certificateSession, summary) } } ?: return
    val guard = guardedReading(reader, now)
    val scope = rememberCoroutineScope()
    val reading = guard.reading
    if (reading == null) {
        if (guard.failed) {
            val voice = VoiceSummary(primaryLocale(LocalConfiguration.current)).error(Issue.INVALID_CERTIFICATE)
            Text(stringResource(R.string.v15_cert_unavailable), Modifier.semantics { stateDescription = voice })
        }
        TextButton(
            onClick = { scope.launch { guard.read(now, null) } },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.v15_cert_inspect)) }
    } else {
        val radar = evaluateCertificateRenewalRadar(summary, now, reading.details.policy)
        if (radar.notice == RenewalNotice.FNMT_SOON) {
            Text(renewalStatus(radar), style = MaterialTheme.typography.titleSmall)
        }
        UsageAndPath(reading.details)
        HolderCheck(reading.holder) { raw -> scope.launch { guard.read(now, raw) } }
    }
}

@Composable
private fun UsageAndPath(end: EndCertificate) {
    val signature = when {
        end.usage.digitalSignature == UsageFlag.SET || end.usage.contentCommitment == UsageFlag.SET ->
            R.string.v15_cert_sign_declared
        end.usage.digitalSignature == UsageFlag.NOT_SET && end.usage.contentCommitment == UsageFlag.NOT_SET ->
            R.string.v15_cert_sign_absent
        else -> R.string.v15_cert_sign_unknown
    }
    val access = when (end.usage.clientAuth) {
        ClientAuth.EXPLICIT -> R.string.v15_cert_access_declared
        ClientAuth.EXCLUDED -> R.string.v15_cert_access_excluded
        else -> R.string.v15_cert_access_unknown
    }
    val chain = when (end.chain.path) {
        PathCheck.LOCALLY_VALID -> R.string.v15_cert_chain_local
        PathCheck.NOT_CHECKED -> R.string.v15_cert_chain_unknown
        else -> R.string.v15_cert_chain_failure
    }
    Text(stringResource(signature))
    Text(stringResource(access))
    Text(stringResource(chain))
    val handler = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    end.renewal.source?.let { guide ->
        TextButton(
            onClick = { failed = runCatching { handler.openUri(guide.url) }.isFailure },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.v15_cert_guide)) }
        if (failed) Text(stringResource(R.string.v15_cert_unavailable))
    }
}

@Composable
private fun HolderCheck(result: HolderNotice?, compare: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    val label = when (result) {
        HolderNotice.INVALID -> R.string.v15_cert_bad_id
        HolderNotice.KIND -> R.string.v15_cert_wrong_kind
        HolderNotice.HOLDER -> R.string.v15_cert_wrong_id
        HolderNotice.ALIKE -> R.string.v15_cert_matches
        HolderNotice.UNKNOWN -> R.string.v15_cert_unknown_id
        null -> null
    }
    if (label != null && value.isEmpty()) {
        Text(stringResource(label), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= HOLDER_LIMIT) value = it },
        label = { Text(stringResource(R.string.v15_cert_expected)) },
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
    )
    TextButton(
        enabled = value.isNotBlank(),
        modifier = Modifier.heightIn(min = 48.dp),
        onClick = { compare(value); value = "" },
    ) { Text(stringResource(R.string.v15_cert_compare)) }
}
