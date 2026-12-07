package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_BYTES
import dev.junta.firmamobile.verification.OFFLINE_CMS_MAX_CONTENT_BYTES
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.io.Closeable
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
                buffer.readTo(document.stream, limit + 1, checkActive)
                checkSize(buffer.size.toLong(), limit)
            }
            checkActive()
            return buffer.snapshotAndClear()
        } finally {
            buffer.clear()
        }
    }

    private const val SNIFF_BYTES = 4096
    private const val INITIAL_CHUNK_BYTES = DEFAULT_BUFFER_SIZE
    private const val MAX_CHUNK_BYTES = 64 * 1024

    private class ReadBuffer {
        private val chunks = ArrayList<ByteArray>()
        private var chunkUsed = 0
        var size = 0
            private set

        fun documentLimit(kind: OfflineInputKind, input: InputStream, checkActive: () -> Unit): Int {
            if (kind != OfflineInputKind.CMS) return kind.maxBytes
            readTo(input, SNIFF_BYTES, checkActive)
            val header = chunks.firstOrNull()?.copyOf(minOf(size, SNIFF_BYTES)) ?: ByteArray(0)
            return try {
                when {
                    OfflinePadesVerifier.isPdf(header) -> OfflinePadesVerifier.MAX_BYTES
                    OfflineXmlPrefix.matches(header) -> XsigVerifier.MAX_XSIG_BYTES
                    else -> OFFLINE_CMS_MAX_BYTES
                }
            } finally { header.fill(0) }
        }

        fun readTo(input: InputStream, end: Int, checkActive: () -> Unit) {
            while (size < end) {
                checkActive()
                val buffer = activeChunk(end - size)
                val count = readProgress(input, buffer, chunkUsed, minOf(end - size, buffer.size - chunkUsed))
                if (count < 0) break
                chunkUsed += count
                size += count
            }
        }

        fun snapshotAndClear(): ByteArray {
            val result = ByteArray(size)
            var offset = 0
            for (chunk in chunks) {
                val length = minOf(chunk.size, size - offset)
                if (length > 0) {
                    chunk.copyInto(result, destinationOffset = offset, startIndex = 0, endIndex = length)
                }
                chunk.fill(0)
                offset += length
            }
            chunks.clear()
            chunkUsed = 0
            return result
        }

        fun clear() {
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
            if (received != 0) return received
            val byte = input.read()
            if (byte >= 0) buffer[offset] = byte.toByte()
            return if (byte < 0) -1 else 1
        }
    }

    private fun checkSize(size: Long?, limit: Int) {
        if (size != null && size > limit) throw OfflineInputTooLargeException()
    }
}
