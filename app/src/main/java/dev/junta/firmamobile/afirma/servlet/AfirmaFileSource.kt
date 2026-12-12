package dev.junta.firmamobile.afirma.servlet

import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface OpenChoice {
    class Selected(val source: AfirmaFileSource) : OpenChoice
    data object Cancelled : OpenChoice
    data object Failed : OpenChoice
}

internal interface AfirmaFileSource {
    fun size(): Long
    fun open(): InputStream
}

/** A declared size is not a trust decision. Check both exact EOF and the app limit. */
internal suspend fun <T> AfirmaFileSource.readOnce(consume: (ByteArray) -> T): T {
    val context = currentCoroutineContext()
    context.ensureActive()
    val declared = size()
    require(declared in 1L..NativeAfirmaLimits.DOCUMENT_BYTES.toLong())
    val bytes = ByteArray(declared.toInt())
    try {
        context.ensureActive()
        open().use { input ->
            var offset = 0
            while (offset < bytes.size) {
                context.ensureActive()
                val count = input.read(bytes, offset, minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset))
                require(count > 0)
                offset += count
            }
            require(input.read() == -1)
        }
        context.ensureActive()
        return consume(bytes)
    } finally {
        bytes.fill(0)
    }
}
