package dev.junta.firmamobile.certificate.dnie

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** DGP developer manual pp. 85–86: two little-endian lengths followed by a zlib stream. */
internal object DnieCertificateBytes {
    private const val HEADER = 2 * Int.SIZE_BYTES
    private const val DER_SEQUENCE = 0x30
    private const val MAX_SIZE = 8192

    fun unpack(file: ByteArray): ByteArray {
        expectDnie(file.size in HEADER + 1..MAX_SIZE)
        val header = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        val size = header.int
        val compressed = header.int
        if (size !in 1..MAX_SIZE && file.first().unsigned() == DER_SEQUENCE) {
            // A canonical, standalone X.509 DER file is also accepted. Never reinterpret a failed inflate.
            DnieTlv(file).apply { skip(DER_SEQUENCE); expectDnie(left == 0) }
            return file.copyOf()
        }
        expectDnie(size in 1..MAX_SIZE && compressed in 1..file.size - HEADER)
        expectDnie(file.isBlankTail(HEADER + compressed))
        return inflate(file, size, compressed)
    }

    private fun inflate(file: ByteArray, size: Int, compressed: Int): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(file, HEADER, compressed)
            ByteArray(size + 1).wiping { output ->
                var count = 0
                while (!inflater.finished()) {
                    val n = inflater.inflate(output, count, output.size - count)
                    expectDnie(n > 0 && count + n <= size)
                    count += n
                }
                expectDnie(count == size && inflater.remaining == 0)
                output.copyOf(size)
            }
        } catch (_: DataFormatException) {
            throw DnieFailure()
        } finally {
            inflater.end()
        }
    }
}
