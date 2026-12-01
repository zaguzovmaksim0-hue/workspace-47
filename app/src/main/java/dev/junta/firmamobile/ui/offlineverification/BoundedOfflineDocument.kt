package dev.junta.firmamobile.ui.offlineverification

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
            return buffer.bytes.copyOf(buffer.size)
        } finally {
            buffer.bytes.fill(0)
        }
    }

    private const val PDF_HEADER_LENGTH = 5

    private class ReadBuffer {
        var bytes = ByteArray(DEFAULT_BUFFER_SIZE)
            private set
        var size = 0
            private set

        fun documentLimit(kind: OfflineInputKind, input: InputStream, checkActive: () -> Unit): Int {
            if (kind != OfflineInputKind.CMS) return kind.maxBytes
            readTo(input, PDF_HEADER_LENGTH, checkActive)
            return if (OfflinePadesVerifier.isPdf(bytes)) kind.maxBytes else OFFLINE_CMS_MAX_BYTES
        }

        fun readTo(input: InputStream, end: Int, checkActive: () -> Unit) {
            while (size < end) {
                checkActive()
                if (size == bytes.size) {
                    val grown = bytes.copyOf(minOf(bytes.size * 2, end))
                    bytes.fill(0)
                    bytes = grown
                }
                val count = readProgress(input, minOf(end, bytes.size) - size)
                if (count < 0) break
                size += count
            }
        }

        private fun readProgress(input: InputStream, count: Int): Int {
            val received = input.read(bytes, size, count)
            if (received != 0) return received
            val byte = input.read()
            if (byte >= 0) bytes[size] = byte.toByte()
            return if (byte < 0) -1 else 1
        }
    }

    private fun checkSize(size: Long?, limit: Int) {
        if (size != null && size > limit) throw OfflineInputTooLargeException()
    }
}
