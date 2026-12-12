package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignature
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Implemented only by a freshly selected SAF target or an in-memory test double. */
internal interface SignedFileDestination {
    fun openOutput(): OutputStream
    fun openReadback(): InputStream
}

/** Returning from CreateDocument or closing a stream is not sufficient evidence of a saved signature. */
internal suspend fun SignedFileDestination.saveVerified(signature: LocalSignature): AfirmaSaveOutcome =
    withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val copy = signature.withBytes { it.copyOf() }
        try {
            context.ensureActive()
            openOutput().use { out ->
                var position = 0
                while (position < copy.size) {
                    context.ensureActive()
                    val length = minOf(DEFAULT_BUFFER_SIZE, copy.size - position)
                    out.write(copy, position, length)
                    position += length
                }
                out.flush()
            }
            context.ensureActive()
            openReadback().use { input -> input.requireContents(signature) }
            AfirmaSaveOutcome.SAVED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AfirmaSaveOutcome.FAILED
        } finally {
            copy.fill(0)
        }
    }

private suspend fun InputStream.requireContents(signature: LocalSignature) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    try {
        var position = 0
        val total = signature.withBytes { it.size }
        while (position < total) {
            currentCoroutineContext().ensureActive()
            val read = read(buffer, 0, minOf(buffer.size, total - position))
            require(read > 0)
            signature.withBytes { bytes ->
                require((0 until read).all { bytes[position + it] == buffer[it] })
            }
            position += read
        }
        require(read() == -1)
    } finally {
        buffer.fill(0)
    }
}
