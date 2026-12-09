package dev.junta.firmamobile.signing

import java.io.Closeable
import java.security.MessageDigest
import kotlin.math.min
import kotlin.math.sqrt

/** Local document capability, revoked with its consent owner; never a URL or a digest. */
class PdfPreviewSource internal constructor(
    private val maxBytes: Int,
    release: () -> Unit = {},
    private val allowLeadingPrefix: Boolean = false,
    private var load: (() -> ByteArray)?,
) : Closeable {
    private val lock = Any()
    private var readerActive = false
    private var cleanup: (() -> Unit)? = if (load != null) release else null

    internal fun <T> withBytes(block: (ByteArray) -> T): T {
        val loader = synchronized(lock) {
            val current = checkNotNull(load)
            // The preview renderer serializes requests; never queue a second borrower here.
            check(!readerActive)
            readerActive = true
            current
        }
        try {
            val bytes = loader()
            try {
                require(bytes.size <= maxBytes && validHeader(bytes, allowLeadingPrefix))
                // Publication linearizes here: a close during loading revokes this borrow.
                synchronized(lock) { check(load != null) }
                return block(bytes)
            } finally { bytes.fill(0) }
        } finally { finishRead() }
    }

    private fun finishRead() {
        val action = synchronized(lock) {
            readerActive = false
            takeCleanupIfClosedAndIdle()
        }
        action?.invoke()
    }

    // Called only under lock. Claim the cleanup once, but execute it outside the lock.
    private fun takeCleanupIfClosedAndIdle(): (() -> Unit)? =
        if (load == null && !readerActive) cleanup.also { cleanup = null } else null

    override fun close() {
        val action = synchronized(lock) {
            load = null
            takeCleanupIfClosedAndIdle()
        }
        action?.invoke()
    }

    override fun toString(): String = "PdfPreviewSource(redacted)"

    internal companion object {
        private const val HEADER = "%PDF-"

        const val HEADER_PREFIX_BYTES = 1024

        fun isPdf(bytes: ByteArray): Boolean = bytes.size >= HEADER.length &&
            HEADER.indices.all { bytes[it] == HEADER[it].code.toByte() }

        /** Optional bound restricts detection to bytes covered by the first signed range. */
        fun hasPdfHeaderInPrefix(bytes: ByteArray, availableBytes: Int = bytes.size): Boolean {
            val lastOffset = minOf(bytes.size, availableBytes.coerceAtLeast(0), HEADER_PREFIX_BYTES) - HEADER.length
            return (0..lastOffset).any { offset ->
                HEADER.indices.all { bytes[offset + it] == HEADER[it].code.toByte() }
            }
        }

        private fun validHeader(bytes: ByteArray, allowLeadingPrefix: Boolean): Boolean =
            if (allowLeadingPrefix) hasPdfHeaderInPrefix(bytes) else isPdf(bytes)

        fun fromLocalInput(
            maxBytes: Int,
            allowLeadingPrefix: Boolean = false,
            load: () -> ByteArray,
        ): PdfPreviewSource? {
            val probe = try { load() } catch (_: Exception) { return null }
            return try {
                if (probe.size <= maxBytes && validHeader(probe, allowLeadingPrefix)) {
                    val size = probe.size
                    val hash = sha256(probe)
                    PdfPreviewSource(maxBytes, { hash.fill(0) }, allowLeadingPrefix) { readPinned(load, size, hash) }
                } else null
            } finally { probe.fill(0) }
        }

        /** The caller keeps revocation in its loader; a later read must still represent the probed document. */
        private fun readPinned(load: () -> ByteArray, size: Int, hash: ByteArray): ByteArray {
            val bytes = load()
            var matched = false
            try {
                require(bytes.size == size)
                val actual = sha256(bytes)
                try { matched = MessageDigest.isEqual(hash, actual) } finally { actual.fill(0) }
                require(matched)
                return bytes
            } finally { if (!matched) bytes.fill(0) }
        }

        private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        fun copyOf(bytes: ByteArray, maxBytes: Int): PdfPreviewSource {
            require(bytes.size <= maxBytes && isPdf(bytes))
            val owned = bytes.copyOf()
            return PdfPreviewSource(maxBytes, { owned.fill(0) }) { owned.copyOf() }
        }
    }
}

internal object PdfPreviewLimits {
    const val TIMEOUT_MS = 3_000L
    private const val MAX_WIDTH = 1080
    private const val MAX_HEIGHT = 1920
    private const val MAX_PIXELS = 1_500_000

    fun dimensions(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = min(
            min(MAX_WIDTH.toDouble() / width, MAX_HEIGHT.toDouble() / height),
            sqrt(MAX_PIXELS.toDouble() / (width.toDouble() * height)),
        )
        return (width * scale).toInt().coerceAtLeast(1) to
            (height * scale).toInt().coerceAtLeast(1)
    }
}
