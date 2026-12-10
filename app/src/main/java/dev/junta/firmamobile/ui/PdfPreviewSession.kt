package dev.junta.firmamobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.junta.firmamobile.signing.PdfPreviewLimits
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private val previewRenderer = Semaphore(1)

internal data class PreviewThumbnail<T>(val image: T, val bytes: Long)
internal data class SessionPage<T>(val image: T, val pageCount: Int)

internal interface PreviewDocument<T> : Closeable {
    val pageCount: Int
    fun render(page: Int): PreviewThumbnail<T>
}

/** Only accessed under the session mutex. Cached images may outlive eviction in Compose. */
internal class PreviewSessionStore<T>(private val open: () -> PreviewDocument<T>) {
    private var document: PreviewDocument<T>? = null
    private var pageCount = 0
    private val cache = LinkedHashMap<Int, PreviewThumbnail<T>>(MAX_CACHE_PAGES, CACHE_LOAD_FACTOR, true)
    var cachedBytes = 0L
        private set
    val cachedPages: Int get() = cache.size

    fun cached(requestedPage: Int): SessionPage<T>? {
        if (pageCount == 0) return null
        val page = requestedPage.coerceIn(0, pageCount - 1)
        return cache[page]?.let { SessionPage(it.image, pageCount) }
    }

    fun read(requestedPage: Int): SessionPage<T> {
        val active = document ?: open().also { document = it }
        val count = active.pageCount
        require(PdfPreviewBudget.acceptsPages(count))
        pageCount = count
        val page = requestedPage.coerceIn(0, count - 1)
        val thumbnail = cache[page] ?: active.render(page).also { cache(page, it) }
        return SessionPage(thumbnail.image, count)
    }

    private fun cache(page: Int, thumbnail: PreviewThumbnail<T>) {
        if (thumbnail.bytes !in 1..MAX_CACHE_BYTES) return
        while (cache.size >= MAX_CACHE_PAGES || cachedBytes + thumbnail.bytes > MAX_CACHE_BYTES) {
            val iterator = cache.entries.iterator()
            cachedBytes -= iterator.next().value.bytes
            iterator.remove()
        }
        cache[page] = thumbnail
        cachedBytes += thumbnail.bytes
    }

    fun reset() {
        cache.clear()
        cachedBytes = 0
        pageCount = 0
        val active = document
        document = null
        active?.close()
    }

    companion object {
        private const val CACHE_LOAD_FACTOR = 0.75f
        const val MAX_CACHE_PAGES = 2
        const val MAX_CACHE_BYTES = 8L * 1024 * 1024
    }
}

/** The mutex covers both native page access and renderer disposal, even across cancelled requests. */
internal class PdfPreviewSession<T>(
    open: () -> PreviewDocument<T>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMs: Long = PdfPreviewLimits.TIMEOUT_MS,
    private val renderPermit: Semaphore = previewRenderer,
) {
    private val mutex = Mutex()
    private val store = PreviewSessionStore(open)
    @Volatile
    var isClosed = false
        private set

    suspend fun read(page: Int): SessionPage<T> = mutex.withLock {
        check(!isClosed)
        currentCoroutineContext().ensureActive()
        store.cached(page)?.let { return@withLock it }
        var preserve = false
        try {
            withTimeout(timeoutMs) {
                renderPermit.withPermit {
                    withContext(dispatcher) {
                        currentCoroutineContext().ensureActive()
                        store.read(page).also { currentCoroutineContext().ensureActive() }
                    }
                }
            }.also { preserve = true }
        } catch (timeout: TimeoutCancellationException) {
            throw timeout
        } catch (cancelled: CancellationException) {
            // Navigation cancels only the request; a timeout invalidates the session's document.
            preserve = true
            throw cancelled
        } finally {
            if (!preserve) {
                isClosed = true
                reset()
            }
        }
    }

    private suspend fun reset() = withContext(NonCancellable + dispatcher) { store.reset() }

    suspend fun close() = withContext(NonCancellable + dispatcher) {
        mutex.withLock {
            if (!isClosed) {
                isClosed = true
                store.reset()
            }
        }
    }
}

internal fun pdfPreviewSession(context: Context, source: PdfPreviewSource): PdfPreviewSession<Bitmap> =
    PdfPreviewSession(open = { openPreviewDocument(context, source) })

private class NativePreviewDocument(private val renderer: PdfRenderer) : PreviewDocument<Bitmap> {
    override val pageCount: Int get() = renderer.pageCount

    override fun render(page: Int): PreviewThumbnail<Bitmap> = renderer.openPage(page).use { nativePage ->
        val (width, height) = PdfPreviewBudget.dimensions(nativePage.width, nativePage.height)
        val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var rendered = false
        try {
            target.eraseColor(Color.WHITE)
            nativePage.render(target, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            PreviewThumbnail(target, target.allocationByteCount.toLong()).also { rendered = true }
        } finally {
            // Only a bitmap never handed to the session can be explicitly recycled.
            if (!rendered) target.recycle()
        }
    }

    override fun close() = renderer.close()
}

private const val PDF_PREVIEW_TEMP_PREFIX = "pdf-preview-"
private const val PDF_PREVIEW_TEMP_SUFFIX = ".tmp"
private val activePreviewTempFiles = mutableSetOf<String>()

private fun openPreviewDocument(context: Context, source: PdfPreviewSource): PreviewDocument<Bitmap> =
    withPreviewTempFile(context.cacheDir) { file ->
        source.withBytes { bytes ->
            require(PdfPreviewBudget.acceptsBytes(bytes.size))
            file.outputStream().use { it.write(bytes) }
        }
        NativePreviewDocument(openPrivateRenderer(file))
    }

internal fun <T> withPreviewTempFile(cacheDir: File, block: (File) -> T): T {
    val file = synchronized(activePreviewTempFiles) {
        File.createTempFile(PDF_PREVIEW_TEMP_PREFIX, PDF_PREVIEW_TEMP_SUFFIX, cacheDir).also {
            activePreviewTempFiles.add(it.absolutePath)
        }
    }
    return try {
        block(file)
    } finally {
        synchronized(activePreviewTempFiles) {
            file.delete()
            activePreviewTempFiles.remove(file.absolutePath)
        }
    }
}

internal fun pruneOrphanedPdfPreviewTempFiles(cacheDir: File) {
    synchronized(activePreviewTempFiles) {
        if (Files.isSymbolicLink(cacheDir.toPath()) || !cacheDir.isDirectory) return
        cacheDir.listFiles()?.forEach { file ->
            if (isOrphanedPdfPreviewTempFile(file)) {
                runCatching { Files.deleteIfExists(file.toPath()) }
            }
        }
    }
}

private fun isOrphanedPdfPreviewTempFile(file: File): Boolean {
    val path = file.toPath()
    val matchesName = file.name.startsWith(PDF_PREVIEW_TEMP_PREFIX) &&
        file.name.endsWith(PDF_PREVIEW_TEMP_SUFFIX)
    return !Files.isSymbolicLink(path) &&
        Files.isRegularFile(path) &&
        matchesName &&
        file.absolutePath !in activePreviewTempFiles
}

private fun openPrivateRenderer(file: File): PdfRenderer {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    var transferred = false
    return Closeable { if (!transferred) descriptor.close() }.use {
        Files.delete(file.toPath())
        PdfRenderer(descriptor).also { transferred = true }
    }
}
