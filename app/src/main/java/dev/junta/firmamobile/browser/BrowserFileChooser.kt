package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.annotation.MainThread
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One explicitly selected upload, owned by a document, not by the whole app. */
class BrowserFileChooser(
    private val navigationEpoch: () -> Long,
    private val isCurrentView: (WebView) -> Boolean,
    private val canRead: (Uri) -> Boolean,
    private val launch: (Intent) -> Unit,
    private val permissionDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Pending(
        val id: Long,
        val owner: WebView,
        val epoch: Long,
        val multiple: Boolean,
        val reply: ValueCallback<Array<Uri>>,
    ) {
        var validation: Job? = null
    }
    internal var onOutcome: (WebView, UploadChooserOutcome) -> Unit = { owner, outcome ->
        (owner as? TrustedJuntaWebView)?.uploadChooserOutcomeListener?.invoke(outcome)
    }
    // Activity navigation cancels the pending child; teardown closes the scope.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var nextRequestId = 0L
    private var pending: Pending? = null
    private var pickerOutstanding = false
    @get:MainThread
    internal val pickerBusy: Boolean get() = pickerOutstanding || pending != null

    @MainThread
    fun open(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        // A live Android picker has an outstanding Activity result. Validation,
        // in contrast, can be superseded once that result has been consumed.
        val epoch = navigationEpoch()
        val eligible = mainScope.isActive && epoch in 0L until Long.MAX_VALUE && isCurrentView(view)
        if (!pickerOutstanding && eligible) cancel()
        val stillEligible =
            eligible && mainScope.isActive && isCurrentView(view) && navigationEpoch() == epoch
        when {
            pickerBusy || !stillEligible -> reject(view, callback, UploadChooserOutcome.Busy)
            params.mode != WebChromeClient.FileChooserParams.MODE_OPEN &&
                params.mode != WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE ->
                reject(view, callback, UploadChooserOutcome.UnsupportedMode)
            else -> launchPicker(view, callback, params, epoch)
        }
        return true
    }

    private fun reject(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        outcome: UploadChooserOutcome,
    ) {
        if (isCurrentView(view)) onOutcome(view, outcome)
        callback.onReceiveValue(null)
    }

    private fun launchPicker(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
        epoch: Long,
    ) {
        val types = UploadAcceptTypes.resolve(params.acceptTypes.orEmpty())
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val request = Pending(++nextRequestId, view, epoch, multiple, callback)
        pending = request
        pickerOutstanding = true
        if (!dispatchBrowserFilePicker { launch(intent) }) {
            pickerOutstanding = false
            finish(request, Selection(outcome = UploadChooserOutcome.PickerUnavailable))
        }
    }

    @MainThread
    fun deliver(resultCode: Int, data: Intent?) {
        if (!pickerOutstanding) return
        pickerOutstanding = false
        val request = pending ?: return
        val selection = try {
            if (resultCode == Activity.RESULT_OK && owns(request)) {
                snapshotSelection(data, request.multiple)
            } else Selection(outcome = UploadChooserOutcome.Cancelled)
        } catch (_: RuntimeException) {
            // A stale provider or unparcelable Activity result must settle the callback.
            Selection(outcome = UploadChooserOutcome.UnreadableProviderFile)
        }
        val uris = selection.uris
        if (uris == null) {
            finish(request, selection)
        } else {
            request.validation = validate(request.id, uris)
        }
    }

    // Never capture Pending: a synchronous provider may outlive cancellation indefinitely.
    private fun validate(requestId: Long, uris: List<Uri>): Job = mainScope.launch {
        val readable = try {
            withContext(permissionDispatcher) {
                uris.all { uri ->
                    ensureActive()
                    readableUri(uri)
                }
            }
        } catch (_: RuntimeException) {
            // A cancelled job must not publish a provider failure.
            ensureActive()
            false
        }
        val selection = if (readable) Selection(uris = uris)
            else Selection(outcome = UploadChooserOutcome.UnreadableProviderFile)
        pending?.takeIf { it.id == requestId }?.let { finish(it, selection) }
    }

    private fun finish(request: Pending, selection: Selection) {
        if (pending === request) {
            val stillOwned = owns(request)
            pending = null
            if (stillOwned) selection.outcome?.takeUnless { it == UploadChooserOutcome.Cancelled }?.let {
                onOutcome(request.owner, it)
            }
            request.reply.onReceiveValue(selection.uris?.takeIf { stillOwned }?.toTypedArray())
        }
    }

    private fun owns(request: Pending): Boolean =
        isCurrentView(request.owner) && navigationEpoch() == request.epoch && pending === request

    private class Selection(val uris: List<Uri>? = null, val outcome: UploadChooserOutcome? = null)

    private fun snapshotSelection(data: Intent?, multiple: Boolean): Selection {
        var invalidSelection = false
        var exceedsLimit = false
        val uris = buildList {
            data?.data?.let(::add)
            data?.clipData?.let { clip ->
                if (clip.itemCount > MAX_FILES) exceedsLimit = true
                for (index in 0 until minOf(clip.itemCount, MAX_FILES)) {
                    val uri = clip.getItemAt(index).uri
                    if (uri == null) invalidSelection = true else add(uri)
                }
            }
        }.distinct()
        val limit = if (multiple) MAX_FILES else 1
        return when {
            exceedsLimit || uris.size > limit -> Selection(outcome = UploadChooserOutcome.TooManyFiles(limit))
            invalidSelection || uris.isEmpty() ->
                Selection(outcome = UploadChooserOutcome.UnreadableProviderFile)
            else -> Selection(uris = uris)
        }
    }

    private fun readableUri(uri: Uri): Boolean =
        uri.scheme == "content" && !uri.authority.isNullOrBlank() && uri.userInfo == null && canRead(uri)

    @MainThread
    fun cancel() {
        val request = pending
        pending = null
        request?.validation?.cancel()
        request?.reply?.onReceiveValue(null)
    }

    @MainThread
    fun close() {
        mainScope.cancel()
        cancel()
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
