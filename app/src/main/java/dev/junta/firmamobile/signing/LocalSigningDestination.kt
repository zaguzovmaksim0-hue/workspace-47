package dev.junta.firmamobile.signing

import java.io.OutputStream

/** No output stream may be opened without positive evidence of a distinct, empty destination. */
internal fun <T : Any> openVerifiedLocalSigningDestination(
    original: T?,
    destination: T,
    querySize: () -> Long?,
    open: () -> OutputStream,
): OutputStream {
    require(original != null && original != destination)
    require(querySize() == 0L)
    return open()
}
