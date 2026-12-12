package dev.junta.firmamobile.ui.docintel

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R
import dev.junta.firmamobile.docintel.DeadlineResult
import dev.junta.firmamobile.docintel.EstimatedReminder
import dev.junta.firmamobile.docintel.ReminderLanguage
import dev.junta.firmamobile.ui.history.SafJournalExportDestination
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** A transient, one-use request. A changed form must never redirect a previous picker result. */
@Composable
internal fun ReminderExport(estimate: DeadlineResult.Estimate) {
    key(estimate) {
        val resolver = LocalContext.current.contentResolver
        val locale = LocalConfiguration.current.locales[0].language
        val language = ReminderLanguage.entries.find { it.name.equals(locale, ignoreCase = true) }
            ?: ReminderLanguage.ES
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf<Any?>(null) }
        var writing by remember { mutableStateOf(false) }
        var saved by remember { mutableStateOf<Boolean?>(null) }

        Text(stringResource(R.string.docintel_ics_note))
        OutlinedButton(
            enabled = !writing && pending == null,
            onClick = { saved = null; pending = Any() },
            modifier = docAction("docintel-export"),
        ) { Text(stringResource(R.string.docintel_save_ics)) }
        when (saved) {
            true -> DocNotice(R.string.docintel_saved, "docintel-saved")
            false -> DocNotice(R.string.docintel_not_saved, "docintel-not-saved")
            null -> Unit
        }
        pending?.let { ticket ->
            LocalReminderPicker(ticket) { destination ->
                if (ticket !== pending) return@LocalReminderPicker
                pending = null
                if (destination == null) {
                    saved = false
                } else {
                    writing = true
                    scope.launch {
                        saved = writeReminder(resolver, destination, estimate, language)
                        writing = false
                    }
                }
            }
        }
    }
}

private class CreateLocalReminder : ActivityResultContracts.CreateDocument("text/calendar") {
    override fun createIntent(context: Context, input: String): Intent = super.createIntent(context, input)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
private fun LocalReminderPicker(ticket: Any, selected: (Uri?) -> Unit) {
    key(ticket) {
        val launcher = rememberLauncherForActivityResult(CreateLocalReminder(), selected)
        LaunchedEffect(ticket) {
            try {
                launcher.launch("recordatorio.ics")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                selected(null)
            }
        }
    }
}

private suspend fun writeReminder(
    resolver: ContentResolver,
    destination: Uri,
    estimate: DeadlineResult.Estimate,
    language: ReminderLanguage,
): Boolean = try {
    runInterruptible(Dispatchers.IO) {
        val bytes = EstimatedReminder.encode(estimate, language)
        try {
            // The existing strict SAF helper requires an empty, append-only content descriptor.
            val target = SafJournalExportDestination(resolver, destination).open() ?: return@runInterruptible false
            target.use { it.write(bytes) }
            true
        } finally {
            bytes.fill(0)
        }
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: IOException) {
    false
} catch (_: RuntimeException) {
    false
}
