package dev.junta.firmamobile.browser.upload

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher

internal data class UploadState(
    val pages: List<UploadPhoto> = emptyList(),
    val limit: UploadLimit? = null,
    val draft: PreparedUpload? = null,
    val problem: UploadProblem? = null,
    val busy: Boolean = false,
)

internal class UploadEditor(
    private var owner: UploadOwner?,
    private val files: UploadFiles,
    private val io: CoroutineDispatcher,
    val canCreate: Boolean,
    private val closed: (Boolean) -> Unit,
) {
    var state by mutableStateOf(UploadState(problem = if (canCreate) null else UploadProblem.DocumentLimit))
    val camera = UploadCamera(this, files) { intent -> owner?.launch?.invoke(intent) == true }
    private var operation: UploadOperation<*>? = null
    val review = UploadPageReview(this, files)
    val live get() = !state.busy && owner?.current?.invoke() == true
    val ready get() = live && review.current == null

    fun useFile() {
        if (ready) release()?.useFile?.invoke()
    }

    /** The chooser itself settles the callback on navigation/teardown. */
    fun cancel(chooserSettles: Boolean = false) {
        val request = release()
        if (!chooserSettles) request?.reply?.invoke(null)
    }

    fun photos() {
        if (ready && canCreate && state.pages.size < UPLOAD_PAGE_LIMIT) {
            state = state.copy(busy = true, problem = null)
            val intent = localImagePicker(state.pages.size + 1 < UPLOAD_PAGE_LIMIT)
            if (owner?.launch?.invoke(intent) != true) {
                state = state.copy(busy = false, problem = UploadProblem.PickerUnavailable)
            }
        }
    }

    fun deliver(resultCode: Int, data: Intent?) {
        state = state.copy(busy = false)
        if (!ready) {
            cancel()
        } else if (camera.active) {
            camera.receive(resultCode)
        } else if (resultCode == Activity.RESULT_OK) {
            try {
                val uris = selectedPhotos(data, UPLOAD_PAGE_LIMIT - state.pages.size)
                val storage = files
                run({ storage.readPhotos(uris, it) }) { state = state.withPages(state.pages + it, files) }
            } catch (failure: UploadFailure) {
                state = state.copy(problem = failure.problem)
            } catch (_: RuntimeException) {
                state = state.copy(problem = UploadProblem.Unreadable)
            }
        }
    }

    fun remove(page: UploadPhoto) {
        if (ready && page in state.pages) {
            state = state.withPages(state.pages - page, files)
            files.discard(page.jpeg)
        }
    }

    fun select(limit: UploadLimit) {
        if (ready && limit != state.limit) {
            state.draft?.let { files.discard(it.file) }
            state = state.copy(limit = limit, draft = null, problem = null)
        }
    }

    fun prepare() {
        val limit = state.limit ?: return
        val pages = state.pages
        if (ready && pages.isNotEmpty() && state.draft == null) {
            val storage = files
            run({ storage.prepare(pages, limit, it) }) { state = state.copy(draft = it) }
        }
    }

    fun attach() {
        val draft = state.draft ?: return
        if (ready && state.limit == draft.limit) {
            val storage = files
            run({ storage.publish(draft, it) }) { uri ->
                release(success = true)?.reply?.invoke(uri)
            }
        }
    }

    internal fun <T> run(work: (() -> Unit) -> T, cleanup: () -> Unit = {}, accept: (T) -> Unit) {
        state = state.copy(busy = true, problem = null)
        operation = UploadOperation(io, work) { result ->
            cleanup()
            operation = null
            state = state.copy(busy = false)
            if (ready) {
                result.fold(accept) { cause ->
                    val problem = (cause as? UploadFailure)?.problem ?: UploadProblem.Processing
                    state.draft?.let { files.discard(it.file) }
                    state = state.copy(problem = problem, draft = null)
                }
            } else {
                cancel()
            }
        }
        operation?.start()
    }

    private fun release(success: Boolean = false): UploadOwner? {
        val request = owner ?: return null
        owner = null
        camera.close()
        review.close()
        operation?.cancel()
        operation = null
        state = UploadState()
        closed(success)
        return request
    }
}

internal fun UploadState.withPages(updated: List<UploadPhoto>, files: UploadFiles): UploadState {
    draft?.let { files.discard(it.file) }
    return copy(pages = updated, draft = null, problem = null)
}

private fun localImagePicker(multiple: Boolean) = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type = "image/*"
    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/jpeg", "image/png", "image/heic", "image/heif", "image/webp"))
    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun selectedPhotos(data: Intent?, remaining: Int): List<Uri> {
    val clip = data?.clipData
    if (clip != null && clip.itemCount > remaining) throw UploadFailure(UploadProblem.PageLimit)
    val photos = buildList {
        // Some pickers repeat the first clip item as data. Preserve every actual clip item in order.
        val items = List(clip?.itemCount ?: 0) { checkNotNull(clip?.getItemAt(it)?.uri) }
        data?.data?.takeUnless { it in items }?.let(::add)
        addAll(items)
    }
    check(photos.isNotEmpty())
    if (photos.size > remaining) throw UploadFailure(UploadProblem.PageLimit)
    return photos
}
