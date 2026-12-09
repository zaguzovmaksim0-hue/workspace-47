package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_CONTENT_BYTES
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.io.Closeable
import java.io.IOException
import java.io.InputStream

internal enum class OfflineInputKind(val maxBytes: Int) {
    CMS(OfflinePadesVerifier.MAX_BYTES),
    ORIGINAL(OFFLINE_CMS_MAX_CONTENT_BYTES),
}

/** The source is temporary and never included in UI state, diagnostics or saved state. */
internal interface OfflineDocumentSource {
    fun declaredSize(): Long?
    fun open(): OfflineOpenedDocument
}

internal class OfflineOpenedDocument(
    // Explicit asset length only, or null when the provider does not declare one.
    val declaredSize: Long?,
    val stream: InputStream,
) : Closeable {
    override fun close() = stream.close()
}

internal class OfflineInputTooLargeException : Exception()

internal object BoundedOfflineDocument {
    fun read(
        source: OfflineDocumentSource,
        kind: OfflineInputKind,
        checkActive: () -> Unit,
    ): ByteArray {
        checkActive()
        val declared = source.declaredSize()
        checkSize(declared, kind.maxBytes)
        checkActive()
        val buffer = ReadBuffer()
        try {
            source.open().use { document ->
                checkSize(document.declaredSize, kind.maxBytes)
                val limit = buffer.documentLimit(kind, document.stream, checkActive)
                checkSize(declared, limit)
                checkSize(document.declaredSize, limit)
                val expected = document.declaredSize?.takeIf { it >= 0 } ?: declared
                buffer.preferKnownLength(expected, document.stream, checkActive)
                buffer.readTo(document.stream, limit + 1, checkActive)
                checkSize(buffer.size.toLong(), limit)
            }
            checkActive()
            return buffer.takeSnapshot()
        } finally {
            buffer.clear()
        }
    }

    private const val SNIFF_BYTES = 4096
    private const val INITIAL_CHUNK_BYTES = DEFAULT_BUFFER_SIZE
    private const val MAX_CHUNK_BYTES = 64 * 1024
    private const val MAX_UNSIGNED_BYTE = 0xff

    private class ReadBuffer {
        private val chunks = ArrayList<ByteArray>()
        private var chunkUsed = 0
        private var reachedEnd = false
        private var knownOutput: ByteArray? = null
        var size = 0
            private set

        fun documentLimit(kind: OfflineInputKind, input: InputStream, checkActive: () -> Unit): Int {
            if (kind != OfflineInputKind.CMS) return kind.maxBytes
            readTo(input, SNIFF_BYTES, checkActive)
            val header = chunks.firstOrNull()?.copyOf(minOf(size, SNIFF_BYTES)) ?: ByteArray(0)
            return try {
                when {
                    OfflineXmlPrefix.matches(header) -> XsigVerifier.MAX_XSIG_BYTES
                    OfflinePadesVerifier.isPdf(header) -> OfflinePadesVerifier.MAX_BYTES
                    else -> OFFLINE_CMS_MAX_BYTES
                }
            } finally { header.fill(0) }
        }

        // Metadata is only a hint. Never give the stream a reference to the returned bytes.
        // A size-matched large document needs one private output and a reusable read page.
        fun preferKnownLength(expected: Long?, input: InputStream, checkActive: () -> Unit) {
            if (expected == null || expected < MAX_CHUNK_BYTES) return
            // Confirm that the source is not a small or empty file with stale metadata.
            readTo(input, SNIFF_BYTES, checkActive)
            if (reachedEnd || expected < size) return
            val destination = ByteArray(expected.toInt())
            copyChunksInto(destination, 0)
            clearChunks()
            knownOutput = destination
        }

        fun readTo(input: InputStream, end: Int, checkActive: () -> Unit) {
            while (size < end && !reachedEnd) {
                checkActive()
                val known = knownOutput?.takeIf { size < it.size }
                val remaining = minOf(end, known?.size ?: end) - size
                val scratch = activeChunk(remaining)
                val count = readProgress(input, scratch, chunkUsed, minOf(remaining, scratch.size - chunkUsed))
                if (count < 0) {
                    reachedEnd = true
                } else {
                    if (known == null) chunkUsed += count else scratch.copyInto(known, size, 0, count)
                    size += count
                }
            }
        }

        // Called only after both the close and final cancellation check succeed.
        fun takeSnapshot(): ByteArray {
            val known = knownOutput
            if (known != null && known.size == size) {
                knownOutput = null
                return known
            }
            val result = ByteArray(size)
            val prefix = minOf(result.size, known?.size ?: 0)
            known?.copyInto(result, endIndex = prefix)
            copyChunksInto(result, prefix)
            return result
        }

        private fun copyChunksInto(result: ByteArray, start: Int) {
            var offset = start
            for (chunk in chunks) {
                val length = minOf(chunk.size, size - offset)
                chunk.copyInto(result, destinationOffset = offset, endIndex = length)
                offset += length
            }
        }

        fun clear() {
            knownOutput?.fill(0)
            clearChunks()
        }

        private fun clearChunks() {
            for (chunk in chunks) chunk.fill(0)
            chunks.clear()
            chunkUsed = 0
        }

        private fun activeChunk(remaining: Int): ByteArray {
            val last = chunks.lastOrNull()
            if (last != null && chunkUsed < last.size) return last
            val capacity = if (chunks.isEmpty()) {
                INITIAL_CHUNK_BYTES
            } else {
                minOf(MAX_CHUNK_BYTES, maxOf(INITIAL_CHUNK_BYTES, remaining))
            }
            return ByteArray(capacity).also {
                chunks.add(it)
                chunkUsed = 0
            }
        }

        private fun readProgress(input: InputStream, buffer: ByteArray, offset: Int, count: Int): Int {
            val received = input.read(buffer, offset, count)
            if (received !in -1..count) throw IOException()
            if (received != 0) return received
            val byte = input.read()
            if (byte !in -1..MAX_UNSIGNED_BYTE) throw IOException()
            if (byte >= 0) buffer[offset] = byte.toByte()
            return if (byte < 0) -1 else 1
        }
    }

    private fun checkSize(size: Long?, limit: Int) {
        if (size != null && size > limit) throw OfflineInputTooLargeException()
    }
}
