package dev.junta.firmamobile.ui.dnie

import dev.junta.firmamobile.certificate.dnie.DnieCertificateReport
import dev.junta.firmamobile.certificate.dnie.DnieFailure
import dev.junta.firmamobile.certificate.dnie.DnieLink
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers

/** Abort invalidates the lease synchronously; potentially blocking platform close belongs on IO. */
internal class DnieTapAttempt(private val can: ByteArray) : DnieLink {
    private val cancelled = AtomicBoolean()
    private val radio = AtomicReference<DnieLink?>()

    fun query(
        connect: () -> DnieLink,
        inspect: (DnieLink, ByteArray) -> DnieCertificateReport,
    ): DnieCertificateReport {
        try {
            if (cancelled.get()) throw DnieFailure(DnieFailure.Reason.CLOSED)
            radio.set(connect())
            if (cancelled.get()) throw DnieFailure(DnieFailure.Reason.CLOSED)
            return inspect(this, can)
        } finally {
            close()
        }
    }

    override fun transfer(command: ByteArray): ByteArray {
        val link = radio.get()
        if (cancelled.get() || link == null) throw DnieFailure(DnieFailure.Reason.CLOSED)
        return link.transfer(command).also {
            if (cancelled.get()) {
                it.fill(0)
                throw DnieFailure(DnieFailure.Reason.CLOSED)
            }
        }
    }

    override fun close() {
        cancelled.set(true)
        can.fill(0)
        radio.getAndSet(null)?.close()
    }

    fun abort() {
        cancelled.set(true)
        can.fill(0)
        radio.getAndSet(null)?.let { link ->
            Dispatchers.IO.dispatch(EmptyCoroutineContext) { link.close() }
        }
    }
}
