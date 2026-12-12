package dev.junta.firmamobile.browser.upload

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val processFolder = UUID.randomUUID().toString()
private const val UPLOAD_ROOT = "smart-upload"

/** Never expose raw input or the working directory. A page only receives a read-only final PDF. */
class SmartUploadFileProvider : FileProvider() {
    override fun onCreate(): Boolean {
        val created = super.onCreate()
        context?.let { app ->
            CoroutineScope(Dispatchers.IO).launch {
                // A killed renderer/activity must not leave an attachment for the next app process.
                listOf("pdf", "work", "capture").forEach { kind ->
                    File(app.cacheDir, "$UPLOAD_ROOT/$kind").listFiles()?.forEach {
                        if (it.name != processFolder) it.deleteRecursively()
                    }
                }
            }
        }
        return created
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r" && uri.pathSegments.firstOrNull() != "capture") {
            throw SecurityException("Read-only attachment")
        }
        return super.openFile(uri, mode)
    }
}

internal fun uploadDirectory(context: Context, kind: String, id: String) =
    File(context.cacheDir, "$UPLOAD_ROOT/$kind/$processFolder/$id")

internal val Context.uploadAuthority: String get() = "$packageName.smartupload"
