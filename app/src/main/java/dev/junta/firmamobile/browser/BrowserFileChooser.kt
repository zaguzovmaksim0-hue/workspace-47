package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/** One explicitly selected upload, owned by a document, not by the whole app. */
class BrowserFileChooser(
    private val navigationEpoch: () -> Long,
    private val isCurrentView: (WebView) -> Boolean,
    private val canRead: (Uri) -> Boolean,
    private val launch: (Intent) -> Unit,
) {
    private data class Pending(
        val owner: WebView,
        val epoch: Long,
        val multiple: Boolean,
        val reply: ValueCallback<Array<Uri>>,
    )
    private var pending: Pending? = null
    private var pickerOutstanding = false
    private val pickerBusy: Boolean get() = pickerOutstanding || pending != null

    fun open(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        // Do not replace a live picker: its eventual Activity result must never
        // be delivered to the callback of a newer document/request.
        val epoch = navigationEpoch()
        if (pickerBusy || epoch !in 0L until Long.MAX_VALUE || !isCurrentView(view)) {
            callback.onReceiveValue(null)
            return true
        }
        if (params.mode != WebChromeClient.FileChooserParams.MODE_OPEN &&
            params.mode != WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        ) {
            callback.onReceiveValue(null)
            return true
        }
        val types = UploadAcceptTypes.resolve(params.acceptTypes.orEmpty())
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pending = Pending(view, epoch, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE, callback)
        pickerOutstanding = true
        if (!dispatchBrowserFilePicker { launch(intent) }) {
            pickerOutstanding = false
            cancel()
        }
        return true
    }

    fun deliver(resultCode: Int, data: Intent?) {
        if (!pickerOutstanding) return
        pickerOutstanding = false
        val request = pending ?: return
        val selected = try {
            if (resultCode == Activity.RESULT_OK && owns(request)) {
                readableSelection(data, request.multiple)?.takeIf { owns(request) }
            } else null
        } catch (_: RuntimeException) {
            // A stale provider or unparcelable Activity result must settle the callback.
            null
        }
        // cancel() may already have answered during validation (and opened a new picker).
        if (pending === request) {
            pending = null
            request.reply.onReceiveValue(selected)
        }
    }

    private fun owns(request: Pending): Boolean =
        isCurrentView(request.owner) && navigationEpoch() == request.epoch && pending === request

    private fun readableSelection(data: Intent?, multiple: Boolean): Array<Uri>? {
        var invalidSelection = false
        val uris = buildList {
            data?.data?.let(::add)
            data?.clipData?.let { clip ->
                if (clip.itemCount > MAX_FILES) invalidSelection = true
                for (index in 0 until minOf(clip.itemCount, MAX_FILES)) {
                    val uri = clip.getItemAt(index).uri
                    if (uri == null) invalidSelection = true else add(uri)
                }
            }
        }.distinct()
        val valid = !invalidSelection && uris.isNotEmpty() && uris.size <= MAX_FILES &&
            (multiple || uris.size == 1) && uris.all { uri ->
                uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
                    uri.userInfo == null && canRead(uri)
            }
        return if (valid) uris.toTypedArray() else null
    }

    fun cancel() {
        val request = pending
        pending = null
        request?.reply?.onReceiveValue(null)
    }

    private companion object {
        const val MAX_FILES = 32
    }
}

/** A launcher unregistered during Activity teardown cannot deliver a later result. */
internal fun dispatchBrowserFilePicker(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: android.content.ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalStateException) {
    false
}
