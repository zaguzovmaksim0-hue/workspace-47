package dev.junta.firmamobile.signing.share

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import dev.junta.firmamobile.certificate.BoundedClearingAccumulator
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal interface ReadCancelHook {
    fun isCanceled(): Boolean
    fun cancel()
    fun setOnCancelListener(listener: () -> Unit)
}

private object NoOpCancelHook : ReadCancelHook {
    override fun isCanceled(): Boolean = false
    override fun cancel() = Unit
    override fun setOnCancelListener(listener: () -> Unit) = Unit
}

private class SignalCancelHook(private val signal: CancellationSignal) : ReadCancelHook {
    override fun isCanceled(): Boolean = signal.isCanceled
    override fun cancel() {
        runCatching { signal.cancel() }
    }
    override fun setOnCancelListener(listener: () -> Unit) {
        signal.setOnCancelListener(listener)
    }
}

private class OversizedDescriptorException : IOException("Content descriptor exceeds maximum allowed size")

private class AssetFileDescriptorInputStream(
    private val afd: AssetFileDescriptor,
) : InputStream() {
    private val delegate: InputStream = try {
        afd.createInputStream()
    } catch (error: IOException) {
        runCatching { afd.close() }
        throw error
    }

    override fun read(): Int = delegate.read()

    override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)

    override fun close() {
        try {
            delegate.close()
        } finally {
            afd.close()
        }
    }
}

private class BoundedReadGuard(
    private val cancelHook: ReadCancelHook,
    private val deadlineNanos: Long,
    private val nowNanos: () -> Long,
) {
    private val activeCloseable = AtomicReference<Closeable?>(null)
    private val aborted = AtomicBoolean(false)

    fun register(closeable: Closeable) {
        activeCloseable.set(closeable)
        if (aborted.get() || cancelHook.isCanceled()) {
            closeQuietly(activeCloseable.getAndSet(null))
        }
    }

    fun clear(closeable: Closeable) {
        activeCloseable.compareAndSet(closeable, null)
    }

    fun abort() {
        if (aborted.compareAndSet(false, true)) {
            cancelHook.cancel()
        }
        closeQuietly(activeCloseable.getAndSet(null))
    }

    fun checkAbortReason(): ShareSignRejectionReason? = when {
        nowNanos() - deadlineNanos >= 0L -> ShareSignRejectionReason.READ_TIMEOUT
        aborted.get() || cancelHook.isCanceled() -> ShareSignRejectionReason.READ_CANCELLED
        else -> null
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable != null) {
            try {
                closeable.close()
            } catch (_: IOException) {
                // Best-effort abort close to unblock stalled providers.
            }
        }
    }
}

private sealed interface OpenResult {
    class Opened(val stream: InputStream) : OpenResult
    class Failed(val reason: ShareSignRejectionReason) : OpenResult
}

private sealed interface SingleRead {
    class Bytes(val data: ByteArray) : SingleRead
    class Failed(val reason: ShareSignRejectionReason) : SingleRead
}

private sealed interface DocumentRead {
    class Ready(val document: ShareSignLoadedDocument) : DocumentRead
    class Failed(val reason: ShareSignRejectionReason) : DocumentRead
}

private object ShareSignStreamDrainer {
    private const val READ_BUFFER_BYTES = 8_192

    suspend fun openBoundedStream(
        uri: String,
        guard: BoundedReadGuard,
        openStream: (String) -> InputStream?,
    ): OpenResult = try {
        val stream = openStream(uri)
        if (stream != null) {
            OpenResult.Opened(stream)
        } else {
            OpenResult.Failed(guard.checkAbortReason() ?: ShareSignRejectionReason.INVALID_FILE_SIZE)
        }
    } catch (_: OversizedDescriptorException) {
        OpenResult.Failed(ShareSignRejectionReason.FILE_TOO_LARGE)
    } catch (_: OperationCanceledException) {
        currentCoroutineContext().ensureActive()
        OpenResult.Failed(guard.checkAbortReason() ?: ShareSignRejectionReason.READ_CANCELLED)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        OpenResult.Failed(guard.checkAbortReason() ?: ShareSignRejectionReason.INVALID_FILE_SIZE)
    } catch (_: SecurityException) {
        OpenResult.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
    }

    suspend fun readBoundedStream(
        stream: InputStream,
        limits: ShareSignLimits,
        remainingBatchBytes: Long,
        guard: BoundedReadGuard,
        allocate: (Int) -> ByteArray,
    ): SingleRead = try {
        guard.register(stream)
        val effectiveLimit = minOf(limits.maxFileBytes, remainingBatchBytes)
        stream.use { input -> drainBounded(input, limits.maxFileBytes, effectiveLimit, guard, allocate) }
    } catch (_: OperationCanceledException) {
        currentCoroutineContext().ensureActive()
        SingleRead.Failed(guard.checkAbortReason() ?: ShareSignRejectionReason.READ_CANCELLED)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        SingleRead.Failed(guard.checkAbortReason() ?: ShareSignRejectionReason.INVALID_FILE_SIZE)
    } catch (_: SecurityException) {
        SingleRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
    } finally {
        guard.clear(stream)
    }

    fun verifyMagicOrZeroize(
        uri: String,
        declaredMimeType: String?,
        data: ByteArray,
    ): DocumentRead {
        var accepted = false
        try {
            val format = ShareSignContentSniffer.sniff(data, declaredMimeType)
            return if (format == null) {
                DocumentRead.Failed(ShareSignRejectionReason.INVALID_CONTENT_MAGIC)
            } else {
                accepted = true
                DocumentRead.Ready(ShareSignLoadedDocument(uri, format, data))
            }
        } finally {
            if (!accepted) data.fill(0)
        }
    }

    private suspend fun drainBounded(
        input: InputStream,
        maxFileBytes: Long,
        effectiveLimit: Long,
        guard: BoundedReadGuard,
        allocate: (Int) -> ByteArray,
    ): SingleRead {
        val maxBytes = effectiveLimit.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val accumulator = BoundedClearingAccumulator(maxBytes, READ_BUFFER_BYTES, allocate)
        val buffer = allocate(READ_BUFFER_BYTES)
        try {
            return drainLoop(input, buffer, accumulator, maxFileBytes, effectiveLimit, guard)
        } finally {
            buffer.fill(0)
            accumulator.clear()
        }
    }

    @Suppress("LongParameterList")
    private suspend fun drainLoop(
        input: InputStream,
        buffer: ByteArray,
        accumulator: BoundedClearingAccumulator,
        maxFileBytes: Long,
        effectiveLimit: Long,
        guard: BoundedReadGuard,
    ): SingleRead {
        var total = 0L
        var failure: ShareSignRejectionReason? = guard.checkAbortReason()
        while (failure == null) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            currentCoroutineContext().ensureActive()
            failure = when {
                read < 0 -> break
                guard.checkAbortReason() != null -> {
                    guard.abort()
                    guard.checkAbortReason()
                }
                total + read.toLong() > effectiveLimit -> if (total + read.toLong() > maxFileBytes) {
                    ShareSignRejectionReason.FILE_TOO_LARGE
                } else {
                    ShareSignRejectionReason.BATCH_TOO_LARGE
                }
                else -> {
                    accumulator.write(buffer, 0, read)
                    total += read.toLong()
                    null
                }
            }
        }
        return when {
            failure != null -> SingleRead.Failed(failure)
            total == 0L -> SingleRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
            else -> SingleRead.Bytes(accumulator.toByteArray())
        }
    }
}

/**
 * Async, cancellable, deadline-bounded reader for admitted [ShareSignRequest] URIs.
 * Re-validates URI scheme, authority, path traversal, and MIME policy before opening any stream,
 * supports [CancellationSignal] and a wall-clock deadline to bound stalled providers, closes
 * descriptors/streams on cancellation or timeout, enforces per-file and total-batch byte caps
 * aligned with [dev.junta.firmamobile.signing.LocalFileSigningController], verifies PDF/XML magic
 * bytes without external XML entities, and zeroizes temporary buffers in finally blocks.
 */
class ShareSignBoundedReader(
    private val limits: ShareSignLimits = ShareSignLimits(),
    private val appPackageName: String = ShareSignPolicy.APP_PACKAGE_PREFIX,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val readTimeoutMillis: Long = DEFAULT_READ_TIMEOUT_MILLIS,
    private val nowNanos: () -> Long = System::nanoTime,
    private val allocate: (Int) -> ByteArray = ::ByteArray,
) {
    init {
        require(readTimeoutMillis > 0L) { "readTimeoutMillis must be positive" }
    }

    suspend fun readBatch(
        request: ShareSignRequest,
        contentResolver: ContentResolver,
        cancellationSignal: CancellationSignal? = null,
    ): ShareSignReadResult {
        val signal = cancellationSignal ?: CancellationSignal()
        return readBatchInternal(
            request = request,
            cancelHook = SignalCancelHook(signal),
            openStream = { uri -> openContentStream(contentResolver, uri, signal) },
        )
    }

    suspend fun readBatch(
        request: ShareSignRequest,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult = readBatchInternal(
        request = request,
        cancelHook = NoOpCancelHook,
        openStream = openStream,
    )

    internal suspend fun readBatch(
        request: ShareSignRequest,
        cancelHook: ReadCancelHook,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult = readBatchInternal(
        request = request,
        cancelHook = cancelHook,
        openStream = openStream,
    )

    private suspend fun readBatchInternal(
        request: ShareSignRequest,
        cancelHook: ReadCancelHook,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult = withContext(ioDispatcher) {
        val rejection = ShareSignPolicy.validate(request, limits, appPackageName)
        if (rejection != null) {
            ShareSignReadResult.Rejected(rejection)
        } else {
            runBoundedBatch(request, cancelHook, openStream)
        }
    }

    private suspend fun runBoundedBatch(
        request: ShareSignRequest,
        cancelHook: ReadCancelHook,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult {
        val deadlineNanos = nowNanos() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMillis)
        val guard = BoundedReadGuard(cancelHook, deadlineNanos, nowNanos)
        cancelHook.setOnCancelListener { guard.abort() }
        val result = withTimeoutOrNull(readTimeoutMillis) {
            val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) guard.abort()
            }
            try {
                readValidatedUris(request, guard, openStream)
            } finally {
                handle?.dispose()
            }
        }
        return if (result != null) {
            result
        } else {
            guard.abort()
            ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_TIMEOUT)
        }
    }

    private suspend fun readValidatedUris(
        request: ShareSignRequest,
        guard: BoundedReadGuard,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult {
        val documents = ArrayList<ShareSignLoadedDocument>(request.uris.size)
        var batchBytesRead = 0L
        var failure: ShareSignRejectionReason? = null
        try {
            var index = 0
            while (index < request.uris.size && failure == null) {
                currentCoroutineContext().ensureActive()
                val loaded = readNextUri(
                    uri = request.uris[index],
                    declaredMimeType = request.mimeType,
                    remainingBatchBytes = limits.maxBatchBytes - batchBytesRead,
                    guard = guard,
                    openStream = openStream,
                )
                when (loaded) {
                    is DocumentRead.Failed -> failure = loaded.reason
                    is DocumentRead.Ready -> {
                        batchBytesRead += loaded.document.bytes.size.toLong()
                        documents.add(loaded.document)
                    }
                }
                index++
            }
            return if (failure != null) {
                ShareSignReadResult.Rejected(failure)
            } else {
                ShareSignReadResult.Loaded(documents)
            }
        } finally {
            if (failure != null || documents.size < request.uris.size) {
                documents.forEach { it.bytes.fill(0) }
            }
        }
    }

    private suspend fun readNextUri(
        uri: String,
        declaredMimeType: String?,
        remainingBatchBytes: Long,
        guard: BoundedReadGuard,
        openStream: (String) -> InputStream?,
    ): DocumentRead {
        val abortReason = guard.checkAbortReason()
        return if (abortReason != null) {
            guard.abort()
            DocumentRead.Failed(abortReason)
        } else {
            loadSingleDocument(uri, declaredMimeType, remainingBatchBytes, guard, openStream)
        }
    }

    private suspend fun loadSingleDocument(
        uri: String,
        declaredMimeType: String?,
        remainingBatchBytes: Long,
        guard: BoundedReadGuard,
        openStream: (String) -> InputStream?,
    ): DocumentRead {
        val opened = ShareSignStreamDrainer.openBoundedStream(uri, guard, openStream)
        val outcome = when (opened) {
            is OpenResult.Failed -> SingleRead.Failed(opened.reason)
            is OpenResult.Opened -> ShareSignStreamDrainer.readBoundedStream(
                stream = opened.stream,
                limits = limits,
                remainingBatchBytes = remainingBatchBytes,
                guard = guard,
                allocate = allocate,
            )
        }
        return when (outcome) {
            is SingleRead.Failed -> DocumentRead.Failed(outcome.reason)
            is SingleRead.Bytes -> ShareSignStreamDrainer.verifyMagicOrZeroize(uri, declaredMimeType, outcome.data)
        }
    }

    private fun openContentStream(
        contentResolver: ContentResolver,
        uri: String,
        signal: CancellationSignal,
    ): InputStream? {
        val afd = contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r", signal) ?: return null
        return if (afd.length > limits.maxFileBytes) {
            afd.close()
            throw OversizedDescriptorException()
        } else {
            AssetFileDescriptorInputStream(afd)
        }
    }

    companion object {
        const val DEFAULT_READ_TIMEOUT_MILLIS = 10_000L
    }
}
