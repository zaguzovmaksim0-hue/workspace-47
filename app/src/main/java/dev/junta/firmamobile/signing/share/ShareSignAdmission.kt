package dev.junta.firmamobile.signing.share

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Validated share-sheet payload waiting for explicit user review and confirmation in MainActivity.
 * Never auto-signs: [requiresUserConfirmation] is enforced as an invariant and [isSourceVerified]
 * is always false because intent referrer metadata is untrusted.
 */
data class ShareSignRequest(
    val uris: List<String>,
    val mimeType: String?,
    val unverifiedSourceLabel: String?,
    val isMultiple: Boolean,
    val fileSizesBytes: Map<String, Long> = emptyMap(),
    val requiresUserConfirmation: Boolean = true,
) {
    val isSourceVerified: Boolean
        get() = false

    init {
        require(requiresUserConfirmation) {
            "Share-sheet signing requests must always require explicit user confirmation."
        }
    }

    override fun toString(): String =
        "ShareSignRequest(count=${uris.size}, mimeType=$mimeType, " +
            "isMultiple=$isMultiple, isSourceVerified=$isSourceVerified, " +
            "requiresUserConfirmation=$requiresUserConfirmation)"
}

data class ShareSignLimits(
    val maxFileCount: Int = ShareSignAdmission.DEFAULT_MAX_FILE_COUNT,
    val maxFileBytes: Long = ShareSignAdmission.DEFAULT_MAX_FILE_BYTES,
    val maxBatchBytes: Long = ShareSignAdmission.DEFAULT_MAX_BATCH_BYTES,
) {
    init {
        require(maxFileCount in 1..ShareSignAdmission.MAX_ALLOWED_FILE_COUNT) {
            "maxFileCount must be in 1..${ShareSignAdmission.MAX_ALLOWED_FILE_COUNT}"
        }
        require(maxFileBytes > 0L) { "maxFileBytes must be positive" }
        require(maxBatchBytes >= maxFileBytes) { "maxBatchBytes must be >= maxFileBytes" }
    }
}

enum class ShareSignRejectionReason {
    EMPTY_REQUEST,
    TOO_MANY_FILES,
    INVALID_URI_SCHEME,
    INTERNAL_AUTHORITY,
    UNSUPPORTED_MIME_TYPE,
    FILE_TOO_LARGE,
    BATCH_TOO_LARGE,
    INVALID_FILE_SIZE,
    INVALID_CONTENT_MAGIC,
    BUSY,
}

enum class ShareSignContentFormat {
    PDF,
    XML,
}

class ShareSignLoadedDocument(
    val uri: String,
    val format: ShareSignContentFormat,
    val bytes: ByteArray,
) {
    override fun toString(): String =
        "ShareSignLoadedDocument(format=$format, sizeBytes=${bytes.size})"
}

sealed interface ShareSignReadResult {
    data class Loaded(val documents: List<ShareSignLoadedDocument>) : ShareSignReadResult
    data class Rejected(val reason: ShareSignRejectionReason) : ShareSignReadResult
}

sealed interface ShareSignAdmissionResult {
    data object Admitted : ShareSignAdmissionResult
    data class Rejected(val reason: ShareSignRejectionReason) : ShareSignAdmissionResult
}

sealed interface ShareSignDelivery {
    data object None : ShareSignDelivery
    data object Stale : ShareSignDelivery
    class Fresh(val request: ShareSignRequest) : ShareSignDelivery {
        override fun toString(): String = "Fresh(count=${request.uris.size})"
    }
}

enum class ShareSignLaunchResult {
    OPENED,
    BUSY,
    REJECTED,
    UNAVAILABLE,
}

/**
 * Bounded, thread-safe in-process intake slot for untrusted external Share Sheet intents.
 * Mirrors [dev.junta.firmamobile.afirma.external.ExternalAfirmaInbox]:
 * - Never replaces a fresh pending request (fail-closed with BUSY).
 * - Stale or clock-rolled-back slots are overwritten by a new valid request and never executed on take().
 * - A failed launcher call withdraws only its own slot.
 */
class ShareSignAdmission(
    private val ttlNanos: Long = TimeUnit.SECONDS.toNanos(DEFAULT_TTL_SECONDS),
    private val nowNanos: () -> Long = System::nanoTime,
    val limits: ShareSignLimits = ShareSignLimits(),
    private val appPackageName: String = ShareSignPolicy.APP_PACKAGE_PREFIX,
) {
    private class Slot(val request: ShareSignRequest, val receivedAt: Long)

    private var pending: Slot? = null

    val maxFileCount: Int
        get() = limits.maxFileCount

    val maxFileBytes: Long
        get() = limits.maxFileBytes

    val maxBatchBytes: Long
        get() = limits.maxBatchBytes

    init {
        require(ttlNanos > 0L) { "ttlNanos must be positive" }
    }

    fun admit(request: ShareSignRequest): ShareSignAdmissionResult =
        when (val result = reserve(request)) {
            is ReserveOutcome.Reserved -> ShareSignAdmissionResult.Admitted
            is ReserveOutcome.Failed -> ShareSignAdmissionResult.Rejected(result.reason)
        }

    fun launchPending(request: ShareSignRequest, launch: () -> Boolean): ShareSignLaunchResult {
        val slot = when (val result = reserve(request)) {
            is ReserveOutcome.Reserved -> result.slot
            is ReserveOutcome.Failed -> return if (result.reason == ShareSignRejectionReason.BUSY) {
                ShareSignLaunchResult.BUSY
            } else {
                ShareSignLaunchResult.REJECTED
            }
        }
        var opened = false
        try {
            opened = launch()
            return if (opened) ShareSignLaunchResult.OPENED else ShareSignLaunchResult.UNAVAILABLE
        } finally {
            if (!opened) {
                synchronized(this) {
                    if (pending === slot) pending = null
                }
            }
        }
    }

    @Synchronized
    fun take(): ShareSignDelivery {
        val slot = pending ?: return ShareSignDelivery.None
        pending = null
        return if (isFresh(slot, nowNanos())) {
            ShareSignDelivery.Fresh(slot.request)
        } else {
            ShareSignDelivery.Stale
        }
    }

    @Synchronized
    fun clear() {
        pending = null
    }

    @Synchronized
    fun hasPending(): Boolean = pending != null

    fun isFileSizeAllowed(sizeBytes: Long): Boolean = sizeBytes in 1L..limits.maxFileBytes

    private sealed interface ReserveOutcome {
        class Reserved(val slot: Slot) : ReserveOutcome
        class Failed(val reason: ShareSignRejectionReason) : ReserveOutcome
    }

    @Synchronized
    private fun reserve(request: ShareSignRequest): ReserveOutcome {
        val rejection = ShareSignPolicy.validate(request, limits, appPackageName)
        val now = nowNanos()
        return when {
            rejection != null -> ReserveOutcome.Failed(rejection)
            pending?.let { isFresh(it, now) } == true -> ReserveOutcome.Failed(ShareSignRejectionReason.BUSY)
            else -> {
                val canonical = request.copy(
                    uris = request.uris.toList(),
                    mimeType = ShareSignPolicy.normalizeMimeType(request.mimeType),
                    fileSizesBytes = request.fileSizesBytes.toMap(),
                    requiresUserConfirmation = true,
                )
                val slot = Slot(canonical, now)
                pending = slot
                ReserveOutcome.Reserved(slot)
            }
        }
    }

    private fun isFresh(slot: Slot, now: Long): Boolean =
        now >= slot.receivedAt && (now - slot.receivedAt) in 0L until ttlNanos

    companion object {
        private const val BYTES_PER_KIB = 1024L
        private const val BYTES_PER_MIB = BYTES_PER_KIB * BYTES_PER_KIB
        private const val DEFAULT_MAX_FILE_MIB = 25L
        private const val DEFAULT_MAX_BATCH_MIB = 50L

        const val DEFAULT_TTL_SECONDS = 30L
        const val DEFAULT_MAX_FILE_COUNT = 20
        const val MAX_ALLOWED_FILE_COUNT = 100
        const val DEFAULT_MAX_FILE_BYTES = DEFAULT_MAX_FILE_MIB * BYTES_PER_MIB
        const val DEFAULT_MAX_BATCH_BYTES = DEFAULT_MAX_BATCH_MIB * BYTES_PER_MIB
        const val MAX_URI_CHARS = 4_096
    }
}

/**
 * Async, cancellable bounded reader for admitted [ShareSignRequest] URIs.
 * Re-validates URI scheme, authority, path traversal, and MIME policy before opening any stream,
 * enforces per-file and total-batch byte caps while streaming, and verifies PDF/XML magic bytes
 * without external XML entities.
 */
class ShareSignBoundedReader(
    private val limits: ShareSignLimits = ShareSignLimits(),
    private val appPackageName: String = ShareSignPolicy.APP_PACKAGE_PREFIX,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private sealed interface SingleRead {
        class Bytes(val data: ByteArray) : SingleRead
        class Failed(val reason: ShareSignRejectionReason) : SingleRead
    }

    private sealed interface DocumentRead {
        class Ready(val document: ShareSignLoadedDocument) : DocumentRead
        class Failed(val reason: ShareSignRejectionReason) : DocumentRead
    }

    suspend fun readBatch(
        request: ShareSignRequest,
        contentResolver: ContentResolver,
    ): ShareSignReadResult = readBatch(request) { uri ->
        runCatching { contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()
    }

    suspend fun readBatch(
        request: ShareSignRequest,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult = withContext(ioDispatcher) {
        val rejection = ShareSignPolicy.validate(request, limits, appPackageName)
        if (rejection != null) {
            ShareSignReadResult.Rejected(rejection)
        } else {
            readValidatedUris(request, openStream)
        }
    }

    private suspend fun readValidatedUris(
        request: ShareSignRequest,
        openStream: (String) -> InputStream?,
    ): ShareSignReadResult {
        val documents = ArrayList<ShareSignLoadedDocument>(request.uris.size)
        var batchBytesRead = 0L
        for (uri in request.uris) {
            currentCoroutineContext().ensureActive()
            val remaining = limits.maxBatchBytes - batchBytesRead
            when (val loaded = loadSingleDocument(uri, request.mimeType, remaining, openStream)) {
                is DocumentRead.Failed -> return ShareSignReadResult.Rejected(loaded.reason)
                is DocumentRead.Ready -> {
                    batchBytesRead += loaded.document.bytes.size.toLong()
                    documents.add(loaded.document)
                }
            }
        }
        return ShareSignReadResult.Loaded(documents)
    }

    private suspend fun loadSingleDocument(
        uri: String,
        declaredMimeType: String?,
        remainingBatchBytes: Long,
        openStream: (String) -> InputStream?,
    ): DocumentRead {
        val stream = try {
            openStream(uri)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return DocumentRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
        return when (val outcome = readBoundedStream(stream, remainingBatchBytes)) {
            is SingleRead.Failed -> DocumentRead.Failed(outcome.reason)
            is SingleRead.Bytes -> {
                val format = ShareSignContentSniffer.sniff(outcome.data, declaredMimeType)
                if (format == null) {
                    DocumentRead.Failed(ShareSignRejectionReason.INVALID_CONTENT_MAGIC)
                } else {
                    DocumentRead.Ready(ShareSignLoadedDocument(uri, format, outcome.data))
                }
            }
        }
    }

    private suspend fun readBoundedStream(
        stream: InputStream,
        remainingBatchBytes: Long,
    ): SingleRead = try {
        val effectiveLimit = minOf(limits.maxFileBytes, remainingBatchBytes)
        stream.use { input -> drainBounded(input, effectiveLimit) }
    } catch (_: IOException) {
        SingleRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
    } catch (_: SecurityException) {
        SingleRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
    }

    private suspend fun drainBounded(input: InputStream, effectiveLimit: Long): SingleRead {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var total = 0L
        var read = input.read(buffer)
        while (read >= 0) {
            currentCoroutineContext().ensureActive()
            total += read.toLong()
            if (total > effectiveLimit) {
                val reason = if (total > limits.maxFileBytes) {
                    ShareSignRejectionReason.FILE_TOO_LARGE
                } else {
                    ShareSignRejectionReason.BATCH_TOO_LARGE
                }
                return SingleRead.Failed(reason)
            }
            output.write(buffer, 0, read)
            read = input.read(buffer)
        }
        return if (total == 0L) {
            SingleRead.Failed(ShareSignRejectionReason.INVALID_FILE_SIZE)
        } else {
            SingleRead.Bytes(output.toByteArray())
        }
    }

    companion object {
        private const val READ_BUFFER_BYTES = 8_192
    }
}

/**
 * Process-wide Share Sheet intake slot shared between [ShareSignEntryActivity] and MainActivity
 * without requiring edits to JuntaFirmaApplication.
 */
object ShareSignAdmissionRegistry {
    @Volatile
    private var instance: ShareSignAdmission = defaultInstance()

    val current: ShareSignAdmission
        get() = instance

    private fun defaultInstance(): ShareSignAdmission = ShareSignAdmission(
        ttlNanos = TimeUnit.SECONDS.toNanos(ShareSignAdmission.DEFAULT_TTL_SECONDS),
        nowNanos = SystemClock::elapsedRealtimeNanos,
    )

    @VisibleForTesting
    internal fun replaceForTest(admission: ShareSignAdmission) {
        instance = admission
    }

    @VisibleForTesting
    internal fun resetForTest() {
        instance = defaultInstance()
    }
}
