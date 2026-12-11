package dev.junta.firmamobile.signing.share

import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Validated share-sheet payload waiting for explicit user review and confirmation in MainActivity.
 * Never auto-signs: [requiresUserConfirmation] is enforced as an invariant.
 */
data class ShareSignRequest(
    val uris: List<String>,
    val mimeType: String?,
    val sourceLabel: String?,
    val isMultiple: Boolean,
    val fileSizesBytes: Map<String, Long> = emptyMap(),
    val requiresUserConfirmation: Boolean = true,
) {
    init {
        require(requiresUserConfirmation) {
            "Share-sheet signing requests must always require explicit user confirmation."
        }
    }

    override fun toString(): String =
        "ShareSignRequest(count=${uris.size}, mimeType=$mimeType, isMultiple=$isMultiple, requiresUserConfirmation=$requiresUserConfirmation)"
}

enum class ShareSignRejectionReason {
    EMPTY_REQUEST,
    TOO_MANY_FILES,
    INVALID_URI_SCHEME,
    UNSUPPORTED_MIME_TYPE,
    FILE_TOO_LARGE,
    INVALID_FILE_SIZE,
    BUSY,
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

internal object ShareSignPolicy {
    private const val CONTENT_PREFIX = "content://"
    private val ALLOWED_MIME_TYPES = setOf(
        "application/pdf",
        "application/xml",
        "text/xml",
        "application/xsig",
        "application/x-xsig",
    )
    private val EXTENSION_FALLBACK_MIME_TYPES = setOf(
        "application/octet-stream",
        "*/*",
    )
    private val ALLOWED_EXTENSIONS = setOf(".pdf", ".xml", ".xsig")

    fun validate(
        request: ShareSignRequest,
        maxFileCount: Int,
        maxFileBytes: Long,
    ): ShareSignRejectionReason? {
        if (request.uris.isEmpty()) return ShareSignRejectionReason.EMPTY_REQUEST
        if (request.uris.size > maxFileCount) return ShareSignRejectionReason.TOO_MANY_FILES
        if (request.uris.any { !isValidContentUri(it) }) return ShareSignRejectionReason.INVALID_URI_SCHEME
        if (!isSupportedMimeOrExtension(request.mimeType, request.uris)) {
            return ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE
        }
        for ((_, size) in request.fileSizesBytes) {
            if (size <= 0L) return ShareSignRejectionReason.INVALID_FILE_SIZE
            if (size > maxFileBytes) return ShareSignRejectionReason.FILE_TOO_LARGE
        }
        return null
    }

    fun isValidContentUri(uri: String): Boolean {
        if (uri.isEmpty() || uri.length > ShareSignAdmission.MAX_URI_CHARS) return false
        if (!uri.startsWith(CONTENT_PREFIX, ignoreCase = true)) return false
        if (uri.any { it == '\\' || it.isWhitespace() || Character.isISOControl(it) }) return false
        val afterScheme = uri.substring(CONTENT_PREFIX.length)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
            if (it >= 0) it else afterScheme.length
        }
        if (authorityEnd <= 0) return false
        val pathPart = afterScheme.substring(authorityEnd).substringBefore('?').substringBefore('#')
        if (pathPart.split('/').any { it == ".." }) return false
        return true
    }

    fun normalizeMimeType(mimeType: String?): String? =
        mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }

    fun isSupportedMimeOrExtension(mimeType: String?, uris: List<String>): Boolean {
        val normalized = normalizeMimeType(mimeType)
        if (normalized in ALLOWED_MIME_TYPES) return true
        if (normalized == null || normalized in EXTENSION_FALLBACK_MIME_TYPES) {
            return uris.isNotEmpty() && uris.all(::hasSupportedExtension)
        }
        return false
    }

    fun hasSupportedExtension(uri: String): Boolean {
        val path = uri.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return ALLOWED_EXTENSIONS.any { path.endsWith(it) }
    }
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
    val maxFileCount: Int = DEFAULT_MAX_FILE_COUNT,
    val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
) {
    private class Slot(val request: ShareSignRequest, val receivedAt: Long)

    private var pending: Slot? = null

    init {
        require(ttlNanos > 0L) { "ttlNanos must be positive" }
        require(maxFileCount in 1..MAX_ALLOWED_FILE_COUNT) {
            "maxFileCount must be in 1..$MAX_ALLOWED_FILE_COUNT"
        }
        require(maxFileBytes > 0L) { "maxFileBytes must be positive" }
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

    fun isFileSizeAllowed(sizeBytes: Long): Boolean = sizeBytes in 1L..maxFileBytes

    private sealed interface ReserveOutcome {
        class Reserved(val slot: Slot) : ReserveOutcome
        class Failed(val reason: ShareSignRejectionReason) : ReserveOutcome
    }

    @Synchronized
    private fun reserve(request: ShareSignRequest): ReserveOutcome {
        val rejection = ShareSignPolicy.validate(request, maxFileCount, maxFileBytes)
        if (rejection != null) return ReserveOutcome.Failed(rejection)

        val now = nowNanos()
        if (pending?.let { isFresh(it, now) } == true) {
            return ReserveOutcome.Failed(ShareSignRejectionReason.BUSY)
        }

        val canonical = request.copy(
            uris = request.uris.toList(),
            mimeType = ShareSignPolicy.normalizeMimeType(request.mimeType),
            fileSizesBytes = request.fileSizesBytes.toMap(),
            requiresUserConfirmation = true,
        )
        val slot = Slot(canonical, now)
        pending = slot
        return ReserveOutcome.Reserved(slot)
    }

    private fun isFresh(slot: Slot, now: Long): Boolean =
        now >= slot.receivedAt && (now - slot.receivedAt) in 0L until ttlNanos

    companion object {
        const val DEFAULT_TTL_SECONDS = 30L
        const val DEFAULT_MAX_FILE_COUNT = 20
        const val MAX_ALLOWED_FILE_COUNT = 100
        const val DEFAULT_MAX_FILE_BYTES = 10L * 1024L * 1024L
        const val MAX_URI_CHARS = 4_096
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
