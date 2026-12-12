package dev.junta.firmamobile.ui.dnie

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReader
import dev.junta.firmamobile.certificate.dnie.DnieCertificateReport
import dev.junta.firmamobile.certificate.dnie.DnieFailure
import dev.junta.firmamobile.certificate.dnie.DnieLink
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class DnieProblem { UNAVAILABLE, DISABLED, UNSUPPORTED, ACCESS, LOST, INVALID, TIMEOUT }

internal sealed interface DnieScreen {
    data object Enter : DnieScreen
    data object Waiting : DnieScreen
    data object Reading : DnieScreen
    data object Closed : DnieScreen
    class Dates(val report: DnieCertificateReport) : DnieScreen
    class Problem(val reason: DnieProblem) : DnieScreen
}

/**
 * Owned by one foreground dialog. Only the count enters Compose state. Tag callbacks are serialized
 * on its UI scope and bound to this exact request, including after timeout, cancellation or rotation.
 */
internal class DnieTapController(
    private val reader: DnieTapReader,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val inspect: (DnieLink, ByteArray) -> DnieCertificateReport = DnieCertificateReader::read,
) : Closeable {
    var screen by mutableStateOf<DnieScreen>(reader.problem?.let(DnieScreen::Problem) ?: DnieScreen.Enter)
        private set
    var count by mutableIntStateOf(0)
        private set
    private val digits = ByteArray(LENGTH)
    private var request: DnieTapAttempt? = null
    private var timer: Job? = null

    fun enter(digit: Int) {
        if (screen == DnieScreen.Enter && count < LENGTH && digit in 0..LAST_DIGIT) {
            digits[count] = ('0'.code + digit).toByte()
            count++
        }
    }

    fun erase() {
        if (screen == DnieScreen.Enter && count > 0) {
            count--
            digits[count] = 0
        }
    }

    fun start() {
        if (screen != DnieScreen.Enter || count != LENGTH) return
        reader.problem?.let { return finish(DnieScreen.Problem(it)) }
        val active = DnieTapAttempt(digits.copyOf())
        clearDigits()
        request = active
        screen = DnieScreen.Waiting
        timer = scope.launch {
            delay(TIMEOUT_MS)
            if (request === active) finish(DnieScreen.Problem(DnieProblem.TIMEOUT))
        }
        val enabled = reader.start { factory -> scope.launch { handle(active, factory) } }
        if (!enabled && request === active) finish(DnieScreen.Problem(DnieProblem.UNAVAILABLE))
    }

    override fun close() = finish(DnieScreen.Closed)

    @Suppress("TooGenericExceptionCaught") // Never surface a provider or driver error containing a raw response.
    private suspend fun handle(active: DnieTapAttempt, factory: () -> DnieLink) {
        if (request !== active || screen != DnieScreen.Waiting) return
        screen = DnieScreen.Reading
        val result = try {
            DnieScreen.Dates(withContext(io) { active.query(factory, inspect) })
        } catch (failure: DnieFailure) {
            DnieScreen.Problem(failure.reason.problem())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            DnieScreen.Problem(DnieProblem.INVALID)
        }
        if (request === active) finish(result)
    }

    private fun finish(next: DnieScreen) {
        val active = request
        request = null
        clearDigits()
        timer?.cancel()
        timer = null
        active?.abort()
        if (active != null) reader.stop()
        screen = next
    }

    private fun clearDigits() {
        digits.fill(0)
        count = 0
    }

    companion object {
        const val LENGTH = 6
        private const val LAST_DIGIT = 9
        private const val TIMEOUT_MS = 30_000L
    }
}

private fun DnieFailure.Reason.problem(): DnieProblem = when (this) {
    DnieFailure.Reason.UNSUPPORTED_PROFILE -> DnieProblem.UNSUPPORTED
    DnieFailure.Reason.ACCESS_FAILED -> DnieProblem.ACCESS
    DnieFailure.Reason.CONNECTION_LOST, DnieFailure.Reason.CLOSED -> DnieProblem.LOST
    DnieFailure.Reason.INVALID_RESPONSE -> DnieProblem.INVALID
}
