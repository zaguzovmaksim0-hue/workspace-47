package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.OperationJournalJson
import java.io.Closeable
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A transient chosen destination, used only on the export worker dispatcher. */
internal fun interface JournalExportDestination {
    fun open(): OutputStream?
}

/**
 * Known provider metadata must not contradict emptiness; the append-only handle must prove it.
 * Never truncate or delete the selection. The stream takes ownership only after successful creation.
 */
internal fun <H : Closeable> openEmptyJournalTarget(
    declaredSize: Long?,
    openAppend: () -> H?,
    sizeOf: (H) -> Long,
    streamFor: (H) -> OutputStream,
): OutputStream? {
    val handle = if (declaredSize == null || declaredSize == 0L) openAppend() else null
    if (handle == null) return null
    var transferred = false
    return try {
        if (sizeOf(handle) == 0L) streamFor(handle).also { transferred = true } else null
    } finally {
        if (!transferred) handle.close()
    }
}

internal object JournalExportWriter {
    suspend fun write(bytes: ByteArray, destination: JournalExportDestination): JournalExportStatus {
        val context = currentCoroutineContext()
        return try {
            check(bytes.size in 1..OperationJournalJson.MAX_EXPORT_BYTES)
            context.ensureActive()
            val stream = destination.open() ?: return JournalExportStatus.FAILED
            stream.use {
                context.ensureActive() // Dismissal during a blocking open must not authorize a later write.
                it.write(bytes)
                it.flush()
                context.ensureActive()
            }
            JournalExportStatus.EXPORTED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Opening, writing, flushing or closing can fail after an external partial write.
            JournalExportStatus.FAILED
        } finally {
            bytes.fill(0)
        }
    }
}
