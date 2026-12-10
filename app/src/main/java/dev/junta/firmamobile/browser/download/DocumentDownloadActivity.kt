package dev.junta.firmamobile.browser.download

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Non-exported activity. Only an in-process random ticket is passed in its
 * Intent; URLs, cookies and response bytes never enter saved-instance extras. */
class DocumentDownloadActivity : ComponentActivity() {
    private lateinit var model: DocumentDownloadModel
    private val destination = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri?.scheme == "content") {
            model.save(uri, contentResolver)
        } else model.pickerCancelled()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        model = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DocumentDownloadModel.forActivity(
                intent.getStringExtra(TICKET)?.let(DocumentDownloadTickets.store::claim),
                applicationContext,
            ) as T
        })[DocumentDownloadModel::class.java]
        setContent {
            dev.junta.firmamobile.ui.theme.JuntaFirmaTheme {
                dev.junta.firmamobile.ui.FilterObscuredTouches()
                DocumentDownloadScreen(
                    model.plan,
                    DownloadPresentation(model.state, model.received, model.problem, model.fileName, model.saved),
                    onStart = model::start,
                    onSave = {
                        if (model.beginPicker()) try {
                            destination.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = model.plan?.mimeType ?: "application/octet-stream"
                                putExtra(Intent.EXTRA_TITLE, model.fileName ?: "documento.bin")
                            })
                        } catch (_: Exception) { model.pickerCancelled() }
                    },
                    onClose = { model.cancel(); finish() },
                )
            }
        }
    }
    companion object {
        private const val TICKET = "download-ticket"
        internal fun prepare(context: Context, plan: DocumentDownloadPlan): Intent? {
            val ticket = DocumentDownloadTickets.store.offer(plan) ?: return null
            return Intent(context, DocumentDownloadActivity::class.java).putExtra(TICKET, ticket)
        }
        internal fun revoke(intent: Intent) {
            intent.getStringExtra(TICKET)?.let(DocumentDownloadTickets.store::revoke)
        }
    }
}

internal enum class DocumentDownloadState {
    OFFER, FETCHING, READY, PICKING, COPYING, SAVED, SAVE_FAILED, FAILED, EXPIRED,
}

/** Rotation retains only in-process state. A killed process cannot silently
 * reconstruct an authenticated GET; the user must generate a fresh download. */
internal class DocumentDownloadModel private constructor(
    val plan: DocumentDownloadPlan?,
    private val directory: () -> File,
    private val release: (StagedDocument) -> Unit,
    private val fetch: suspend (DocumentDownloadPlan, File, (Long) -> Unit) -> StagedDocument,
) : ViewModel() {
    constructor(plan: DocumentDownloadPlan?, directory: File) :
        this(plan, { directory }, DownloadStageIo::close, ::fetchDownload)

    /** Custom worker transports retain their synchronous release contract for the files they return. */
    constructor(
        plan: DocumentDownloadPlan?,
        directory: File,
        fetch: suspend (DocumentDownloadPlan, File, (Long) -> Unit) -> StagedDocument,
    ) : this(plan, { directory }, StagedDocument::close, fetch)

    companion object {
        fun forActivity(plan: DocumentDownloadPlan?, context: Context) = DocumentDownloadModel(
            plan, { File(context.cacheDir, "browser-documents") }, DownloadStageIo::close, ::fetchDownload,
        )
    }

    var state by mutableStateOf(when {
        plan == null -> DocumentDownloadState.EXPIRED
        plan.isInline -> DocumentDownloadState.FETCHING
        else -> DocumentDownloadState.OFFER
    })
        private set
    var received by mutableStateOf(plan?.inline?.bytes ?: 0L)
        private set
    var problem by mutableStateOf<DocumentDownloadProblem?>(null)
        private set
    var fileName by mutableStateOf(plan?.fileName)
        private set
    var saved by mutableStateOf<SavedDownloadActions?>(null)
        private set
    private var staged: StagedDocument? = plan?.inline
    private var job: Job? = null
    private var fetchOwnsPlan = false

    init {
        if (plan?.isInline == true) job = viewModelScope.launch {
            val complete = withContext(Dispatchers.IO) { plan.completeOnDisk() }
            if (state == DocumentDownloadState.FETCHING) {
                if (!complete) releaseCurrent()
                state = if (complete) DocumentDownloadState.READY else DocumentDownloadState.EXPIRED
            }
        }
    }

    fun start() {
        val request = plan ?: return
        if (state != DocumentDownloadState.OFFER) return
        state = DocumentDownloadState.FETCHING
        val running = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val fetchingJob = checkNotNull(coroutineContext[Job])
            // Do not return a closeable across withContext: cancellation during dispatch
            // back to Main would otherwise lose the freshly-created private file.
            var pending: StagedDocument? = null
            try {
                withContext(Dispatchers.IO) {
                    val cache = directory()
                    StagedDocument.pruneStale(cache, System.currentTimeMillis())
                    pending = fetch(request, cache, progressReporter(fetchingJob))
                }
                if (isCurrentFetch(state, job, fetchingJob)) {
                    val result = checkNotNull(pending)
                    staged = result
                    pending = null
                    fileName = result.fileName ?: request.fileName
                    received = result.bytes
                    state = DocumentDownloadState.READY
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (isCurrentFetch(state, job, fetchingJob)) {
                    problem = (failure as? DocumentDownloadException)?.problem ?: DocumentDownloadProblem.NETWORK
                    state = DocumentDownloadState.FAILED
                }
            } finally {
                pending?.let(release)
            }
        }
        // Install ownership before execution, including cancellation before the worker starts.
        // Completion runs only after the IO block and pending-stage cleanup have exited.
        fetchOwnsPlan = true
        job = running
        running.invokeOnCompletion { request.discard() }
        running.start()
    }

    private fun progressReporter(fetchingJob: Job): (Long) -> Unit {
        var lastPublished = 0L
        return { count ->
            val now = System.nanoTime()
            if (now - lastPublished >= 100_000_000L) {
                lastPublished = now
                viewModelScope.launch { if (isCurrentFetch(state, job, fetchingJob)) received = count }
            }
        }
    }

    fun beginPicker(): Boolean {
        val canPick = state in setOf(DocumentDownloadState.READY, DocumentDownloadState.SAVE_FAILED)
        if (!canPick || staged == null) return false
        state = DocumentDownloadState.PICKING
        return true
    }
    fun pickerCancelled() { if (state == DocumentDownloadState.PICKING) state = DocumentDownloadState.READY }
    fun save(uri: Uri, resolver: ContentResolver) {
        val source = staged
        if (source == null || state != DocumentDownloadState.PICKING) return
        if (!SavedDownloadActions.isDocumentUri(uri)) { state = DocumentDownloadState.SAVE_FAILED; return }
        state = DocumentDownloadState.COPYING
        job = viewModelScope.launch {
            val exportingJob = coroutineContext[Job]!!
            var committed = false
            var wasEmptyBeforeWrite = false
            var recoverableFailure = false
            try {
                val finished = withContext(Dispatchers.IO) {
                    wasEmptyBeforeWrite = isConfirmedEmptyDocument(resolver, uri)
                    val receipt = source.file.inputStream().use { input ->
                        val destination = resolver.openOutputStream(uri, "wt")
                            ?: throw java.io.IOException("Destination unavailable")
                        destination.use { output ->
                            BoundedDocumentCopy.copy(input, output, DocumentDownloadPlan.MAX_BYTES, source.bytes,
                                active = { exportingJob.isActive })
                        }
                    }
                    check(receipt.bytes == source.bytes && receipt.sha256 == source.sha256)
                    // The file is complete. A cancellation during optional provider metadata lookup
                    // must not delete a verified document the user already saved.
                    committed = true
                    checkNotNull(SavedDownloadActions.read(resolver, uri, receipt.bytes))
                }
                finishSave(finished)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { recoverableFailure = true }
            finally {
                if (!committed && wasEmptyBeforeWrite) withContext(NonCancellable + Dispatchers.IO) {
                    // Only remove a newly created empty document; never delete pre-existing user files.
                    runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                }
                // Do not expose retry while deletion of the earlier destination
                // is still running: a provider may reuse a just-created URI.
                if (recoverableFailure && state == DocumentDownloadState.COPYING) {
                    state = DocumentDownloadState.SAVE_FAILED
                }
            }
        }
    }
    private suspend fun finishSave(finished: SavedDownloadActions) {
        // Detach once before crossing dispatchers; close and cancellation cannot own the same file.
        val completed = staged
        staged = null
        if (completed != null) withContext(NonCancellable + Dispatchers.IO) { releaseOwned(completed) }
        if (state == DocumentDownloadState.COPYING) {
            saved = finished
            state = DocumentDownloadState.SAVED
        }
    }

    fun cancel() {
        state = DocumentDownloadState.EXPIRED
        saved = null
        job?.cancel(); releaseCurrent()
        // Revoke authorization now, but do not wipe the form while the IO worker
        // can still be copying its mutable body. The fetch completion owns disposal.
        if (fetchOwnsPlan) plan?.clientIdentity?.close() else plan?.discard()
    }
    private fun releaseCurrent() {
        val owned = staged
        staged = null
        owned?.let(::releaseOwned)
    }
    private fun releaseOwned(source: StagedDocument) {
        val owner = plan
        if (owner != null && source === owner.inline) owner.discard() else release(source)
    }
    override fun onCleared() { cancel() }
}

private fun isConfirmedEmptyDocument(resolver: ContentResolver, uri: Uri): Boolean = runCatching {
    resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        val column = cursor.getColumnIndex(OpenableColumns.SIZE)
        column >= 0 && cursor.moveToFirst() &&
            cursor.getType(column) == Cursor.FIELD_TYPE_INTEGER &&
            cursor.getLong(column) == 0L
    } == true
}.getOrDefault(false)

private suspend fun fetchDownload(
    plan: DocumentDownloadPlan, directory: File, progress: (Long) -> Unit,
): StagedDocument = DocumentDownloadTransport().fetch(plan, directory, progress)
