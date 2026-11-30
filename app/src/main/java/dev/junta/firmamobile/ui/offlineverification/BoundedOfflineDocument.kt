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
        // Inspect the signature header before selecting the PDF or CMS budget.
        // Grow only as bytes arrive, including for providers with unknown or inaccurate sizes.
        var scratch = ByteArray(DEFAULT_BUFFER_SIZE)
        var size = 0
        try {
            source.open().use { document ->
                var limit = kind.maxBytes
                var sniff = kind == OfflineInputKind.CMS
                checkSize(document.declaredSize, limit)
                while (true) {
                    checkActive()
                    if (sniff && size >= 5) {
                        if (!OfflinePadesVerifier.isPdf(scratch)) limit = OFFLINE_CMS_MAX_BYTES
                        checkSize(declared, limit)
                        checkSize(document.declaredSize, limit)
                        sniff = false
                    }
                    if (size == scratch.size) {
                        val grown = scratch.copyOf(minOf(scratch.size * 2, limit + 1))
                        scratch.fill(0)
                        scratch = grown
                    }
                    val count = if (sniff) 5 - size else minOf(scratch.size - size, limit + 1 - size)
                    val read = document.stream.read(scratch, size, count)
                    if (read < 0) break
                    if (read == 0) {
                        val byte = document.stream.read()
                        if (byte < 0) break
                        scratch[size++] = byte.toByte()
                    } else size += read
                    if (size > limit) throw OfflineInputTooLargeException()
                }
            }
            checkActive()
            return scratch.copyOf(size)
        } finally {
            scratch.fill(0)
        }
    }

    private fun checkSize(size: Long?, limit: Int) {
        if (size != null && size > limit) throw OfflineInputTooLargeException()
    }
}
