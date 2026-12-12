package dev.junta.firmamobile.certificate.dnie

import java.io.Closeable

/** A single, resourceless-on-close tag lease. The caller owns and wipes both buffers. */
internal interface DnieLink : Closeable {
    fun transfer(command: ByteArray): ByteArray
}

private const val STATUS_BYTES = 2
private const val MAX_RESPONSE = 256 + STATUS_BYTES
private const val OK = 0x90
private const val MAX_COMMAND = 261

/** No automatic 6C correction, GET RESPONSE, reset, reconnect or replay. */
internal fun DnieLink.exchange(
    command: ByteArray,
    refusal: DnieFailure.Reason = DnieFailure.Reason.INVALID_RESPONSE,
): ByteArray = command.wiping {
    expectDnie(it.size in Int.SIZE_BYTES..MAX_COMMAND)
    transfer(it).wiping { reply ->
        expectDnie(reply.size in STATUS_BYTES..MAX_RESPONSE)
        val status = reply.size - STATUS_BYTES
        expectDnie(reply[status].unsigned() == OK && reply.last().unsigned() == 0, refusal)
        reply.copyOf(status)
    }
}
