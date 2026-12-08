package dev.junta.firmamobile.certificate

import java.io.InputStream

internal fun readBounded(input: InputStream): ByteArray? {
    val output = BoundedClearingAccumulator(Pkcs12Loader.MAX_INPUT_BYTES)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    return try {
        var total = 0
        while (true) {
            val read = input.readWithProgress(buffer)
            if (read == -1) break
            total += read
            if (total > Pkcs12Loader.MAX_INPUT_BYTES) return null
            output.write(buffer, 0, read)
        }
        output.toByteArray()
    } finally {
        buffer.fill(0)
        output.clear()
    }
}

/** A document provider may return zero for a non-empty bulk read. Never spin on that response. */
private fun InputStream.readWithProgress(buffer: ByteArray): Int {
    val count = read(buffer)
    if (count != 0) return count
    val octet = read()
    return if (octet < 0) -1 else {
        buffer[0] = octet.toByte()
        1
    }
}
