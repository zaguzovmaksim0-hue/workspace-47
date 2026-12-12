package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContract
import dev.junta.firmamobile.afirma.servlet.AfirmaFileSource
import dev.junta.firmamobile.afirma.servlet.OpenChoice
import java.io.InputStream

/** No filename, directory hint, URL, persistent grant or delegate-provided extra crosses this boundary. */
internal class AfirmaOpenDocument(context: Context) : ActivityResultContract<Unit, OpenChoice>() {
    private val app = context.applicationContext

    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)

    override fun parseResult(resultCode: Int, intent: Intent?): OpenChoice = when (resultCode) {
        Activity.RESULT_CANCELED -> OpenChoice.Cancelled
        Activity.RESULT_OK -> selectedDocument(intent, writing = false)?.let {
            OpenChoice.Selected(SafFileSource(app, it))
        } ?: OpenChoice.Failed
        else -> OpenChoice.Failed
    }
}

/** Never query DISPLAY_NAME. Only one transient, explicitly chosen and bounded document is opened. */
private class SafFileSource(private val app: Context, private val uri: Uri) : AfirmaFileSource {
    override fun size(): Long {
        app.requireExternalDocument(uri)
        val columns = arrayOf(OpenableColumns.SIZE)
        return checkNotNull(app.contentResolver.query(uri, columns, null, null, null)).use { cursor ->
            require(cursor.count == 1 && cursor.moveToFirst())
            val index = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            require(!cursor.isNull(index))
            cursor.getLong(index)
        }
    }

    override fun open(): InputStream = checkNotNull(app.contentResolver.openInputStream(uri))
}
