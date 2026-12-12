package dev.junta.firmamobile.certificate.dnie

import java.io.Closeable
import java.security.MessageDigest

/** FNMT DNIe 3.0 command manual §9, p. 82. No identifier supplied by a tag becomes a command. */
@Suppress("MagicNumber") // ISO file identifiers, not offsets or sizes.
internal enum class DnieFile(val directory: Int, val id: Int, val limit: Int) {
    DIRECTORY(0x5015, 0x6004, 8192), AUTHENTICATION(0x6061, 0x7001, 8192), SIGNATURE(0x6061, 0x7002, 8192),
}

internal class PacePoints(val local: ByteArray, val remote: ByteArray)

internal fun interface DnieFiles {
    fun read(file: DnieFile): ByteArray
}

/** Only authenticated, finite reads of the published public PKCS#15 routes. */
internal class DnieChannel private constructor(
    private val link: DnieLink,
    private val messaging: DnieMessaging,
) : DnieFiles, Closeable {
    private var closed = false

    @Synchronized
    override fun read(file: DnieFile): ByteArray {
        expectDnie(!closed, DnieFailure.Reason.CLOSED)
        var complete = false
        return try {
            select(MASTER, directory = true)
            select(file.directory, directory = true)
            val size = select(file.id, directory = false)
            expectDnie(size in 1..file.limit)
            collect(size).also { complete = true }
        } finally {
            if (!complete) close()
        }
    }

    private fun select(id: Int, directory: Boolean): Int {
        val header = byteArrayOf(PROTECTED, SELECT.toByte(), 0, 0)
        val command = messaging.command(header, byteArrayOf((id ushr Byte.SIZE_BITS).toByte(), id.toByte()), null)
        return transact(command).wiping { DnieFci.size(it, id, directory) }
    }

    private fun collect(length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        try {
            while (offset < length) {
                val count = minOf(MAX_READ, length - offset)
                val header = byteArrayOf(
                    PROTECTED, READ.toByte(), (offset ushr Byte.SIZE_BITS).toByte(), offset.toByte(),
                )
                transact(messaging.command(header, byteArrayOf(), count)).wiping {
                    expectDnie(it.size == count)
                    it.copyInto(result, offset)
                }
                offset += count
            }
            return result
        } finally {
            if (offset < length) result.fill(0)
        }
    }

    private fun transact(command: ByteArray): ByteArray = link.exchange(command).wiping(messaging::response)

    @Synchronized
    override fun close() {
        closed = true
        messaging.clear()
    }

    companion object {
        private const val MAX_READ = 208
        private const val MASTER = 0x3f00
        private const val PROTECTED: Byte = 0x0c
        private const val SELECT = 0xa4
        private const val READ = 0xb0

        fun <T> authenticated(
            link: DnieLink,
            secret: ByteArray,
            points: PacePoints,
            exchange: (ByteArray) -> ByteArray,
            read: (DnieFiles) -> T,
        ): T = secret.wiping {
            PaceCrypto.derive(secret, PaceKey.AUTHENTICATE).wiping { key ->
                confirm(key, points.local, points.remote, exchange)
                PaceCrypto.derive(secret, PaceKey.ENCRYPT).wiping { encryption ->
                    secret.fill(0)
                    DnieChannel(link, DnieMessaging(encryption, key)).use { reader -> read(reader) }
                }
            }
        }

        private fun confirm(key: ByteArray, local: ByteArray, remote: ByteArray, exchange: (ByteArray) -> ByteArray) {
            PaceCrypto.token(key, remote).wiping { sent ->
                exchange(sent).wiping { received ->
                    PaceCrypto.token(key, local).wiping { expected ->
                        expectDnie(MessageDigest.isEqual(expected, received), DnieFailure.Reason.ACCESS_FAILED)
                    }
                }
            }
        }
    }
}
