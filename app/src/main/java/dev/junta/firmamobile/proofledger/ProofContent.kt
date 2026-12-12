package dev.junta.firmamobile.proofledger

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** The bytes themselves are never part of the ledger. Stream ownership stays with the caller of read. */
internal class ProofContent(val byteCount: Int, val hash: String) {
    init {
        require(byteCount in 1..MAX_FILE_BYTES && hash.isProofHash())
    }

    companion object {
        const val MAX_FILE_BYTES = 32 * 1024 * 1024
        private const val MAX_BYTE = 0xff

        @Throws(IOException::class)
        fun read(stream: InputStream): ProofContent {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            try {
                while (true) {
                    val limit = minOf(buffer.size, MAX_FILE_BYTES - total + 1)
                    val count = readChunk(stream, buffer, limit)
                    if (count < 0) break
                    total += count
                    if (total > MAX_FILE_BYTES) throw IOException("Evidence file exceeds size limit")
                    digest.update(buffer, 0, count)
                }
                if (total == 0) throw IOException("Empty evidence file")
                return ProofContent(total, digest.digest().toHexString())
            } finally {
                buffer.fill(0)
            }
        }

        private fun readChunk(stream: InputStream, buffer: ByteArray, limit: Int): Int {
            val count = stream.read(buffer, 0, limit)
            if (count !in -1..limit) throw IOException("Invalid read length")
            if (count != 0) return count
            val single = stream.read()
            if (single !in -1..MAX_BYTE) throw IOException("Invalid byte")
            if (single >= 0) buffer[0] = single.toByte()
            return if (single == -1) -1 else 1
        }
    }
}

private const val HASH_LENGTH = 64
internal fun String.isProofHash(): Boolean = length == HASH_LENGTH && all { it in '0'..'9' || it in 'a'..'f' }
