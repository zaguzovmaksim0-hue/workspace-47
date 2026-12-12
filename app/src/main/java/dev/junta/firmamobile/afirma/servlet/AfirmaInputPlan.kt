package dev.junta.firmamobile.afirma.servlet

import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference

/**
 * A bounded unresolved request, not an empty document. Only the selected byte stream can
 * complete it, once. It does not hold a URI, provider name or display name for the input.
 */
internal class AfirmaInputPlan(
    val format: String,
    val algorithm: String,
    val saving: Boolean,
    select: (ByteArray) -> AfirmaServletParseResult,
) : Closeable {
    private val handoff = AtomicReference<((ByteArray) -> AfirmaServletParseResult)?>(select)

    fun select(bytes: ByteArray): AfirmaServletInvocation = try {
        val consume = checkNotNull(handoff.getAndSet(null))
        require(bytes.size in 1..NativeAfirmaLimits.DOCUMENT_BYTES)
        val result = consume(bytes)
        require(result is AfirmaServletParseResult.Accepted)
        result.invocation
    } finally {
        bytes.fill(0)
    }

    override fun close() {
        handoff.set(null)
    }
}
