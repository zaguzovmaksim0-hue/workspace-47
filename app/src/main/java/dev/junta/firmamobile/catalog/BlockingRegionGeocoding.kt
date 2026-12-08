package dev.junta.firmamobile.catalog

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

private const val LEGACY_GEOCODER_DEADLINE_MILLIS = 8_000L
private val legacyGeocodingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val legacyGeocodingSlot = Semaphore(1)
private data class GeocodingReply<T>(val value: T)

internal suspend fun <T> blockingRegionGeocoding(
    timeoutMillis: Long = LEGACY_GEOCODER_DEADLINE_MILLIS,
    call: () -> T,
): T {
    // The deadline includes waiting for the worker. A cancelled waiter leaves the queue.
    val reply = withTimeoutOrNull(timeoutMillis) {
        legacyGeocodingSlot.acquire()
        val request = legacyGeocodingScope.async { call() }
        // Only actual completion releases the slot: an uninterruptible Binder call may outlive its caller.
        request.invokeOnCompletion { legacyGeocodingSlot.release() }
        try {
            GeocodingReply(request.await())
        } finally {
            request.cancel()
        }
    }
    return (reply ?: throw IOException("Geocoder deadline exceeded")).value
}
