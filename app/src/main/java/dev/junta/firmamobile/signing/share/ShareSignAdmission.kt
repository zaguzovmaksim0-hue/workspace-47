package dev.junta.firmamobile.signing.share

import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import dev.junta.firmamobile.signing.BouncyCastleCadesSigner
import java.util.concurrent.TimeUnit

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
    MULTIPLE_NOT_SUPPORTED,
    TOO_MANY_FILES,
    INVALID_URI_SCHEME,
    INTERNAL_AUTHORITY,
    UNSUPPORTED_MIME_TYPE,
    FILE_TOO_LARGE,
    BATCH_TOO_LARGE,
    INVALID_FILE_SIZE,
    INVALID_CONTENT_MAGIC,
    READ_TIMEOUT,
    READ_CANCELLED,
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
 * - Enforces a bounded admission TTL (default 30s, max 5 minutes) so stale or clock-rolled-back
 *   slots expire automatically, are overwritten by new valid requests, and never execute on take().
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
        val maxTtlNanos = TimeUnit.SECONDS.toNanos(MAX_TTL_SECONDS)
        require(ttlNanos in 1L..maxTtlNanos) {
            "ttlNanos must be in 1..$maxTtlNanos"
        }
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
    fun hasPending(): Boolean {
        val slot = pending
        return slot != null && isFresh(slot, nowNanos())
    }

    @Synchronized
    fun purgeExpired(): Boolean {
        val slot = pending
        val expired = slot != null && !isFresh(slot, nowNanos())
        if (expired) pending = null
        return expired
    }

    fun isFileSizeAllowed(sizeBytes: Long): Boolean = sizeBytes in 1L..limits.maxFileBytes

    private sealed interface ReserveOutcome {
        class Reserved(val slot: Slot) : ReserveOutcome
        class Failed(val reason: ShareSignRejectionReason) : ReserveOutcome
    }

    @Synchronized
    private fun reserve(request: ShareSignRequest): ReserveOutcome {
        val rejection = ShareSignPolicy.validate(request, limits, appPackageName)
        val now = nowNanos()
        val activeSlot = pending?.takeIf { isFresh(it, now) }
        if (activeSlot == null) pending = null
        return when {
            rejection != null -> ReserveOutcome.Failed(rejection)
            activeSlot != null -> ReserveOutcome.Failed(ShareSignRejectionReason.BUSY)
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
        const val DEFAULT_TTL_SECONDS = 30L
        const val MAX_TTL_SECONDS = 300L
        const val DEFAULT_MAX_FILE_COUNT = 1
        const val MAX_ALLOWED_FILE_COUNT = 100
        const val DEFAULT_MAX_FILE_BYTES = BouncyCastleCadesSigner.MAX_INPUT_BYTES.toLong()
        const val DEFAULT_MAX_BATCH_BYTES = DEFAULT_MAX_FILE_BYTES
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
