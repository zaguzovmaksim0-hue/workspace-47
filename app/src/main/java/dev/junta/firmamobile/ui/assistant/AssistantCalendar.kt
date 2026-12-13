package dev.junta.firmamobile.ui.assistant

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.JournalExportWriter
import dev.junta.firmamobile.ui.history.SafJournalExportDestination
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class CreateCalendar : ActivityResultContracts.CreateDocument("text/calendar") {
    override fun createIntent(context: Context, input: String): Intent = super.createIntent(context, input)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

/** A one-use picker per result; stale returns have neither a live ticket nor any writable data. */
@Composable
internal fun CalendarSave(calendar: String) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember(calendar) { mutableStateOf<Any?>(null) }
    var writing by remember(calendar) { mutableStateOf(false) }
    var saved by remember(calendar) { mutableStateOf<Boolean?>(null) }
    Button(
        modifier = action("calendar"),
        onClick = { saved = null; pending = Any() },
        enabled = !writing && pending == null,
    ) {
        Text(stringResource(S.va_calendar_save))
    }
    saved?.let { Muted(if (it) S.va_saved else S.va_not_saved) }
    pending?.let { ticket ->
        key(ticket) {
            CalendarPicker { destination ->
                if (pending !== ticket) return@CalendarPicker
                pending = null
                if (destination == null) {
                    saved = false
                } else {
                    writing = true
                    scope.launch {
                        saved = saveCalendar(resolver, destination, calendar)
                        writing = false
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarPicker(selected: (Uri?) -> Unit) {
    val picker = rememberLauncherForActivityResult(CreateCalendar(), selected)
    LaunchedEffect(Unit) {
        try {
            picker.launch("Firma.ics")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            selected(null)
        }
    }
}

/** Reuse the append-only SAF path, including cancellation after provider open and byte cleanup. */
private suspend fun saveCalendar(resolver: ContentResolver, uri: Uri, calendar: String): Boolean =
    withContext(Dispatchers.IO) {
        val target = SafJournalExportDestination(resolver, uri)
        JournalExportWriter.write(calendar.encodeToByteArray(), target) == JournalExportStatus.EXPORTED
    }
