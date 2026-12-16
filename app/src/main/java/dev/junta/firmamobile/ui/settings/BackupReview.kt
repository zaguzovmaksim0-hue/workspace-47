package dev.junta.firmamobile.ui.settings

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import dev.junta.firmamobile.R
import dev.junta.firmamobile.backupguard.BackupCheck
import dev.junta.firmamobile.diagnostics.inspectBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GENERATION_LENGTH = 19
private class LocalInput : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private fun Uri?.admitted() = this?.takeIf {
    it.scheme == ContentResolver.SCHEME_CONTENT && !it.authority.isNullOrBlank()
}

@Composable
internal fun BackupReview() {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var minimum by remember { mutableStateOf("") }
    var archive by remember { mutableStateOf<Uri?>(null) }
    var result by remember { mutableStateOf<BackupCheck?>(null) }
    var busy by remember { mutableStateOf(false) }
    val zip = rememberLauncherForActivityResult(LocalInput()) {
        busy = false
        archive = it.admitted()
    }
    val key = rememberLauncherForActivityResult(LocalInput()) { selected ->
        val material = selected.admitted()?.takeUnless { it == archive }
        val source = archive
        val floor = minimum.toLongOrNull()
        archive = null
        if (source != null && material != null && floor != null) {
            scope.launch {
                result = withContext(Dispatchers.IO) { checkFiles(resolver, source, material, floor) }
                busy = false
            }
        } else {
            if (selected != null) result = BackupCheck.Rejected.KEY_UNAVAILABLE
            busy = false
        }
    }
    Text(stringResource(R.string.v15_cert_backup_scope), Modifier.maintenanceNote())
    OutlinedTextField(
        value = minimum,
        onValueChange = { raw ->
            if (raw.length <= GENERATION_LENGTH && raw.all { it in '0'..'9' }) {
                minimum = raw
                result = null
            }
        },
        enabled = !busy && archive == null,
        label = { Text(stringResource(R.string.v15_cert_floor)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    BackupAction(archive != null, busy, (minimum.toLongOrNull() ?: 0) > 0, result) { stage ->
        result = null
        if (stage == BackupStep.RESET) {
            archive = null
        } else {
            busy = true
            val picker = if (stage == BackupStep.KEY) key else zip
            runCatching { picker.launch(arrayOf("*/*")) }.onFailure {
                busy = false
                result = BackupCheck.Rejected.READ_FAILED
            }
        }
    }
}

private enum class BackupStep { ARCHIVE, KEY, RESET }

private fun checkFiles(resolver: ContentResolver, source: Uri, material: Uri, floor: Long): BackupCheck =
    runCatching {
        val input = checkNotNull(resolver.openInputStream(material))
        inspectBackup(floor, input) { checkNotNull(resolver.openInputStream(source)) }
    }.getOrDefault(BackupCheck.Rejected.READ_FAILED)

@Composable
private fun BackupAction(
    selected: Boolean,
    busy: Boolean,
    ready: Boolean,
    result: BackupCheck?,
    onStep: (BackupStep) -> Unit,
) {
    val step = if (selected) BackupStep.KEY else BackupStep.ARCHIVE
    Button({ onStep(step) }, actionLine, enabled = !busy && ready, colors = maintenanceButtonColors()) {
        Text(stringResource(if (selected) R.string.v15_cert_key else R.string.v15_cert_archive))
    }
    if (!busy && selected) TextButton({ onStep(BackupStep.RESET) }, actionLine) {
        Text(stringResource(R.string.cancel))
    }
    val status = when (result) {
        is BackupCheck.Verified -> stringResource(R.string.v15_cert_verified, result.generation, result.files)
        BackupCheck.Rejected.DOWNGRADE -> stringResource(R.string.v15_cert_old_backup)
        is BackupCheck.Rejected -> stringResource(R.string.v15_cert_invalid_backup)
        null -> if (busy) stringResource(R.string.v15_cert_working) else null
    }
    if (status != null) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}
