package dev.junta.firmamobile.certificate.dnie

import android.nfc.Tag
import android.nfc.tech.IsoDep
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal interface DnieRadio : Closeable {
    val limit: Int
    fun connect()
    fun exchange(data: ByteArray): ByteArray
}

/**
 * Blocking work belongs on an IO dispatcher. close() deliberately takes no transfer lock:
 * Android specifies that closing IsoDep from another thread aborts a blocked RF operation.
 */
internal class IsoDepDnieLink(private val radio: DnieRadio) : DnieLink {
    private val closed = AtomicBoolean()
    private var connected = false

    @Synchronized
    override fun transfer(command: ByteArray): ByteArray {
        expectDnie(!closed.get(), DnieFailure.Reason.CLOSED)
        var completed = false
        return try {
            accessRadio {
                if (!connected) {
                    radio.connect()
                    connected = true
                    if (closed.get()) {
                        radio.close()
                        throw DnieFailure(DnieFailure.Reason.CLOSED)
                    }
                }
                expectDnie(command.size <= radio.limit, DnieFailure.Reason.UNSUPPORTED_PROFILE)
                radio.exchange(command).also {
                    if (closed.get()) {
                        it.fill(0)
                        throw DnieFailure(DnieFailure.Reason.CLOSED)
                    }
                    completed = true
                }
            }
        } finally {
            if (!completed) close()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try {
                accessRadio(radio::close)
            } catch (_: DnieFailure) {
                // Already irrevocably closed; never reconnect to clean up a vanished tag.
                return
            }
        }
    }

    companion object {
        private const val TRANSCEIVE_TIMEOUT_MS = 4_000

        fun from(tag: Tag): IsoDepDnieLink = accessRadio {
            val tech = IsoDep.get(tag) ?: throw DnieFailure(DnieFailure.Reason.UNSUPPORTED_PROFILE)
            IsoDepDnieLink(object : DnieRadio {
                override val limit: Int get() = tech.maxTransceiveLength
                override fun connect() {
                    tech.connect()
                    tech.timeout = TRANSCEIVE_TIMEOUT_MS
                }
                override fun exchange(data: ByteArray): ByteArray = tech.transceive(data)
                override fun close() = tech.close()
            })
        }

        private inline fun <T> accessRadio(block: () -> T): T = try {
            block()
        } catch (_: IOException) {
            throw DnieFailure(DnieFailure.Reason.CONNECTION_LOST)
        } catch (_: SecurityException) {
            throw DnieFailure(DnieFailure.Reason.CONNECTION_LOST)
        } catch (_: IllegalStateException) {
            throw DnieFailure(DnieFailure.Reason.CONNECTION_LOST)
        }
    }
}
