package dev.junta.firmamobile.signing

import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun interface SigningExpiryHandle {
    fun cancel()
}

internal fun interface SigningExpiryScheduler {
    fun schedule(
        delay: Duration,
        action: () -> Unit,
    ): SigningExpiryHandle
}

internal class CoroutineSigningExpiryScheduler(
    private val scope: CoroutineScope,
) : SigningExpiryScheduler {
    override fun schedule(
        delay: Duration,
        action: () -> Unit,
    ): SigningExpiryHandle {
        require(!delay.isNegative && !delay.isZero)
        // delay(Long) uses whole milliseconds. Never fire consent expiry before its deadline.
        val millis = Math.incrementExact(delay.minusNanos(1).toMillis())
        val job = scope.launch {
            delay(millis)
            action()
        }
        return SigningExpiryHandle(job::cancel)
    }
}
