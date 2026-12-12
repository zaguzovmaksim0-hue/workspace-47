package dev.junta.firmamobile.certificate.dnie

import java.security.MessageDigest

/** ICAO Doc 9303-11 §§9.8.5, 9.8.7: SSC, AES-CBC with E(Kenc, SSC) and eight-byte CMAC. */
internal class DnieMessaging(
    private val encryption: ByteArray,
    private val authentication: ByteArray,
) {
    private val counter = ByteArray(PaceCrypto.BLOCK)

    fun command(header: ByteArray, data: ByteArray, expected: Int?): ByteArray {
        increment(counter)
        val cipher = if (data.isEmpty()) byteArrayOf() else pad(data).wiping { plaintext ->
            val encrypted = iv().wiping { PaceCrypto.crypt(true, encryption, it, plaintext) }
            DnieTlv.encode(ENCRYPTED, byteArrayOf(1) + encrypted)
        }
        val length = if (expected == null) byteArrayOf() else DnieTlv.encode(LE, byteArrayOf(expected.toByte()))
        val objects = cipher + length
        val mac = checksum(pad(header) + objects)
        val body = objects + DnieTlv.encode(AUTHENTICATOR, mac)
        return header + body.size.toByte() + body + 0
    }

    fun response(frame: ByteArray): ByteArray {
        increment(counter)
        val fields = DnieTlv(frame)
        val data = if (fields.nextIs(ENCRYPTED)) fields.take(ENCRYPTED) else null
        val status = fields.take(STATUS)
        val signedEnd = fields.offset
        val supplied = fields.only(AUTHENTICATOR)
        expectDnie(supplied.size == PaceCrypto.TOKEN)
        expectDnie(MessageDigest.isEqual(checksum(frame.copyOf(signedEnd)), supplied))
        // No status handling or decryption before authenticating the entire ordered envelope.
        expectDnie(status.contentEquals(byteArrayOf(OK.toByte(), 0)))
        return if (data == null) byteArrayOf() else decrypt(data)
    }

    fun clear() {
        counter.fill(0)
        encryption.fill(0)
        authentication.fill(0)
    }

    private fun checksum(message: ByteArray): ByteArray =
        pad(counter + message).wiping { PaceCrypto.mac(authentication, it) }

    private fun iv(): ByteArray = PaceCrypto.crypt(true, encryption, ByteArray(PaceCrypto.BLOCK), counter)

    private fun decrypt(data: ByteArray): ByteArray {
        expectDnie(data.isNotEmpty() && data[0].unsigned() == 1)
        val ciphertext = data.copyOfRange(1, data.size)
        val plain = iv().wiping { PaceCrypto.crypt(false, encryption, it, ciphertext) }
        return plain.wiping {
            val marker = it.indexOfLast { octet -> octet != 0.toByte() }
            expectDnie(marker >= it.size - PaceCrypto.BLOCK && it[marker] == PADDING)
            it.copyOf(marker)
        }
    }

    private fun pad(data: ByteArray): ByteArray {
        val padding = PaceCrypto.BLOCK - data.size % PaceCrypto.BLOCK
        return data.copyOf(data.size + padding).also { it[data.size] = PADDING }
    }

    companion object {
        private const val ENCRYPTED = 0x87
        private const val LE = 0x97
        private const val STATUS = 0x99
        private const val AUTHENTICATOR = 0x8e
        private const val OK = 0x90
        private const val PADDING = Byte.MIN_VALUE

        fun increment(counter: ByteArray) {
            val index = counter.indexOfLast { it != (-1).toByte() }
            expectDnie(index >= 0)
            counter[index]++
            counter.fill(0, index + 1)
        }
    }
}
