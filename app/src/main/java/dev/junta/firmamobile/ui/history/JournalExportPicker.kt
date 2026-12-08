package dev.junta.firmamobile.ui.history

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import java.io.OutputStream

internal const val JOURNAL_EXPORT_FILENAME = "local-verification-journal.json"

internal class LocalJournalCreateDocument : ActivityResultContracts.CreateDocument("application/json") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

/** Registered only after an explicit click, with an immutable per-request ticket and a fresh registry key. */
@Composable
internal fun journalCreateDocumentPicker(controller: VerificationJournalController, ticket: JournalExportTicket) {
    key(controller, ticket) {
        val resolver = LocalContext.current.contentResolver
        val launcher = rememberLauncherForActivityResult(LocalJournalCreateDocument()) { uri ->
            controller.exportTo(ticket, uri?.let { SafJournalExportDestination(resolver, it) })
        }
        LaunchedEffect(controller, ticket) {
            try {
                launcher.launch(JOURNAL_EXPORT_FILENAME)
            } catch (_: RuntimeException) {
                controller.exportLaunchFailed(ticket)
            }
        }
    }
}

/** Only a transient reference; no display-name query, persistence grant, logging or sharing. */
internal class SafJournalExportDestination(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val descriptorSize: (ParcelFileDescriptor) -> Long = { it.statSize },
) : JournalExportDestination {
    override fun open(): OutputStream? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) return null
        val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (column >= 0 && cursor.moveToFirst() && cursor.getType(column) == Cursor.FIELD_TYPE_INTEGER) {
                cursor.getLong(column)
            } else {
                null
            }
        }
        // Missing SIZE is inconclusive; the append-only descriptor must independently prove emptiness.
        // "wa", unlike "wt" or "w", requests append without ever truncating existing bytes.
        return openEmptyJournalTarget(size, { resolver.openFileDescriptor(uri, "wa") }, descriptorSize) {
            ParcelFileDescriptor.AutoCloseOutputStream(it)
        }
    }
}
