package dev.junta.firmamobile.certificate.dnie

import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue

/**
 * An independent card-side fixture. It consumes the official G.1-derived access transcript,
 * then generates exact protected commands and responses via JCE, not the production encoder.
 */
internal class SyntheticCertificateLink(
    files: Map<DnieFile, ByteArray>,
    private val loseAt: Int? = null,
    wrongSelectedId: Boolean = false,
) : DnieLink {
    private val handshake = ScriptLink()
    private val transcript = ArrayDeque<Pair<ByteArray, ByteArray>>()
    private val frames = mutableListOf<ByteArray>()
    private val encryption = SecretKeySpec("F5F0E35C0D7161EE6724EE513A0D9A7F".bytes(), "AES")
    private val authentication = SecretKeySpec("FE251C7858B356B24514B3BD5F4297D1".bytes(), "AES")
    private var ssc = 0
    var count = 0
        private set
    var closed = false
        private set
    val done: Boolean get() = closed && transcript.isEmpty()

    init {
        listOf(DnieFile.DIRECTORY, DnieFile.AUTHENTICATION, DnieFile.SIGNATURE).forEach { file ->
            val raw = files.getValue(file)
            select(0x3f00, 11, directory = true)
            select(file.directory, 8, directory = true)
            select(file.id, raw.size, directory = false, wrongId = wrongSelectedId)
            for (offset in raw.indices step 208) {
                val size = minOf(raw.size - offset, 208)
                val requested = byteArrayOf(0x97.toByte(), 1, size.toByte())
                val header = byteArrayOf(0x0c, 0xb0.toByte()) + short(offset)
                transcript += command(header, requested) to response(raw.copyOfRange(offset, offset + size))
            }
        }
    }

    override fun transfer(command: ByteArray): ByteArray {
        check(!closed)
        count++
        if (handshake.count < 7) return handshake.transfer(command)
        frames += command
        if (count == loseAt) throw DnieFailure(DnieFailure.Reason.CONNECTION_LOST)
        val (expected, reply) = transcript.removeFirst()
        assertArrayEquals(expected, command)
        frames += reply
        return reply
    }

    override fun close() {
        handshake.close()
        closed = true
    }

    fun assertCleared() {
        handshake.assertClosed()
        assertTrue(frames.all { frame -> frame.all { it == 0.toByte() } })
    }

    private fun select(id: Int, size: Int, directory: Boolean, wrongId: Boolean = false) {
        val expected = command("0CA40000".bytes(), encrypted(ssc + 1, short(id)))
        val selected = if (wrongId) 0x7003 else id
        val descriptor = if (directory) 0x38 else 0x24
        val fci = "6F0C850A".bytes() + descriptor.toByte() + short(selected) + short(size) + "00FFFFFFFF".bytes()
        transcript += expected to response(fci)
    }

    private fun command(header: ByteArray, data: ByteArray): ByteArray {
        val body = data + checksum(++ssc, padded(header) + data)
        return header + body.size.toByte() + body + 0
    }

    private fun response(plain: ByteArray): ByteArray {
        val data = encrypted(++ssc, plain) + "99029000".bytes()
        return data + checksum(ssc, data) + "9000".bytes()
    }

    private fun encrypted(step: Int, plain: ByteArray): ByteArray {
        val iv = aes(ByteArray(16), counter(step))
        val bytes = aes(iv, padded(plain))
        val length = bytes.size + 1
        val len = if (length < 128) byteArrayOf(length.toByte()) else byteArrayOf(0x81.toByte(), length.toByte())
        return byteArrayOf(0x87.toByte()) + len + 1 + bytes
    }

    private fun aes(iv: ByteArray, plain: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, encryption, IvParameterSpec(iv))
        doFinal(plain)
    }

    private fun checksum(step: Int, data: ByteArray): ByteArray = Mac.getInstance("AESCMAC", provider).run {
        init(authentication)
        "8E08".bytes() + doFinal(padded(counter(step) + data)).copyOf(8)
    }

    private fun short(value: Int): ByteArray = ByteBuffer.allocate(2).putShort(value.toShort()).array()
    private fun counter(value: Int): ByteArray = ByteBuffer.allocate(16).putInt(12, value).array()
    private fun padded(data: ByteArray): ByteArray = data + 0x80.toByte() + ByteArray(15 - data.size % 16)

    private companion object {
        val provider = BouncyCastleProvider()
    }
}
