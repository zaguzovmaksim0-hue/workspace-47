package dev.junta.firmamobile.certificate.dnie

/** No APDU, secrets, card identifiers or platform exception text cross the reader boundary. */
internal class DnieFailure(val reason: Reason = Reason.INVALID_RESPONSE) : Exception() {
    enum class Reason { UNSUPPORTED_PROFILE, ACCESS_FAILED, INVALID_RESPONSE, CONNECTION_LOST, CLOSED }
}

internal fun expectDnie(valid: Boolean, reason: DnieFailure.Reason = DnieFailure.Reason.INVALID_RESPONSE) {
    if (!valid) throw DnieFailure(reason)
}

/** Only caller-owned buffers. No promise of erasure for immutable JVM or crypto-provider internals. */
internal inline fun <T> ByteArray.wiping(block: (ByteArray) -> T): T = try {
    block(this)
} finally {
    fill(0)
}
