package dev.junta.firmamobile.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.R
import dev.junta.firmamobile.diagnostics.ReviewHistory
import dev.junta.firmamobile.diagnostics.ShareSolutionCopy
import dev.junta.firmamobile.diagnostics.reviewStats
import dev.junta.firmamobile.diagnostics.supportReport
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.JournalExportWriter
import dev.junta.firmamobile.ui.history.LocalJournalCreateDocument
import dev.junta.firmamobile.ui.history.SafJournalExportDestination
import dev.junta.firmamobile.ui.primaryLocale
import dev.junta.firmamobile.voicesummary.VoiceSummary
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Saving { READY, PICKING, WRITING, DONE, FAILED }

@Composable
internal fun SupportPanel(journal: OperationJournalSnapshot?, busy: Boolean) {
    val context = LocalContext.current
    val voice = VoiceSummary(primaryLocale(LocalConfiguration.current))
    val description = if (journal == null) Modifier else {
        Modifier.semantics { stateDescription = voice.history(journal) }
    }
    Text(stringResource(R.string.v15_cert_report_scope), description.maintenanceNote())
    var state by remember { mutableStateOf(Saving.READY) }
    var inviteFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    when (state) {
        Saving.PICKING -> SavePicker(journal, scope) { state = it }
        Saving.WRITING -> Text(stringResource(R.string.v15_cert_working))
        else -> {
            val status = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            if (state == Saving.DONE) Text(stringResource(R.string.v15_cert_saved), status)
            if (state == Saving.FAILED) Text(stringResource(R.string.v15_cert_failed), status)
            Button({ state = Saving.PICKING }, actionLine, colors = maintenanceButtonColors()) {
                Text(stringResource(R.string.v15_cert_save))
            }
        }
    }
    TextButton(
        onClick = {
            inviteFailed = runCatching { context.startActivity(ShareSolutionCopy.invitation(context)) }.isFailure
        },
        modifier = actionLine,
    ) { Text(stringResource(R.string.v15_cert_invite)) }
    if (inviteFailed) Text(stringResource(R.string.v15_cert_unavailable))
    if (journal != null && !busy) OptionalRating(journal)
}

@Composable
private fun SavePicker(journal: OperationJournalSnapshot?, scope: CoroutineScope, update: (Saving) -> Unit) {
    val context = LocalContext.current.applicationContext
    val launcher = rememberLauncherForActivityResult(LocalJournalCreateDocument()) { uri ->
        if (uri == null) {
            update(Saving.READY)
        } else {
            update(Saving.WRITING)
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    val records = (context as? JuntaFirmaApplication)?.sanitizedLogger?.snapshot()
                    val json = supportReport(Build.VERSION.SDK_INT, journal, records)
                    val target = SafJournalExportDestination(context.contentResolver, uri)
                    json != null &&
                        JournalExportWriter.write(json.toByteArray(), target) == JournalExportStatus.EXPORTED
                }
                update(if (saved) Saving.DONE else Saving.FAILED)
            }
        }
    }
    LaunchedEffect(Unit) {
        runCatching { launcher.launch("firma-mobile.json") }.onFailure { update(Saving.FAILED) }
    }
}

@Composable
private fun OptionalRating(journal: OperationJournalSnapshot) {
    val context = LocalContext.current
    val history = remember(context) { ReviewHistory(context.applicationContext) }
    var visible by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(history) {
        visible = withContext(Dispatchers.IO) { history.admit(reviewStats(journal, false), Instant.now()) }
    }
    if (visible) {
        TextButton(
            onClick = {
                val link = Uri.parse("market://details?id=${context.packageName}")
                val intent = Intent(Intent.ACTION_VIEW, link).setPackage("com.android.vending")
                failed = runCatching { context.startActivity(intent) }.isFailure
                visible = failed
            },
            modifier = actionLine,
        ) { Text(stringResource(R.string.v15_cert_feedback)) }
        if (failed) Text(stringResource(R.string.v15_cert_unavailable))
        TextButton({ history.decline(); visible = false }, actionLine) {
            Text(stringResource(R.string.v15_cert_decline))
        }
    }
}
