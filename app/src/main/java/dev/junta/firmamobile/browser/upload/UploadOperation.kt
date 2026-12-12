package dev.junta.firmamobile.browser.upload

import java.io.IOException
import java.util.concurrent.Semaphore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PROCESSING_TIMEOUT_MS = 45_000L
private val workerSlots = Semaphore(2)

/** The deadline runs beside the worker, not inside a possibly uninterruptible provider read. */
internal class UploadOperation<T>(
    private val io: CoroutineDispatcher,
    private val work: (() -> Unit) -> T,
    private var receive: ((Result<T>) -> Unit)?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun start() {
        scope.launch {
            delay(PROCESSING_TIMEOUT_MS)
            settle(Result.failure(UploadFailure(UploadProblem.Timeout)))
        }
        scope.launch {
            val result = withContext(io) {
                boundedUploadOperation { work { ensureActive() } }
            }
            settle(result)
        }
    }

    fun cancel() {
        receive = null
        scope.cancel()
    }

    private fun settle(result: Result<T>) {
        val callback = receive
        cancel()
        callback?.invoke(result)
    }
}

private fun <T> boundedUploadOperation(work: () -> T): Result<T> {
    if (!workerSlots.tryAcquire()) return Result.failure(UploadFailure(UploadProblem.Timeout))
    return try {
        Result.success(work())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: IOException) {
        Result.failure(failure)
    } catch (_: RuntimeException) {
        Result.failure(UploadFailure(UploadProblem.Processing))
    } catch (lowMemory: OutOfMemoryError) {
        // Do not silently make a partial PDF when Android cannot allocate another bitmap.
        Result.failure(lowMemory)
    } finally {
        workerSlots.release()
    }
}
