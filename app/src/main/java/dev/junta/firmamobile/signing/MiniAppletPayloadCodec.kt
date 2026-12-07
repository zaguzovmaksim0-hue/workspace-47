package dev.junta.firmamobile.signing

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal object MiniAppletPayloadCodec {
    private const val MAGIC = 0x4A464D31
    private const val HEADER_BYTES = 12

    fun encode(data: ByteArray, extraProperties: String): ByteArray {
        // Valid UTF-8 needs at least one byte per UTF-16 code unit. Bound the work first.
        require(extraProperties.length <= PendingSignRequestStore.MAX_PAYLOAD_BYTES - HEADER_BYTES - data.size)
        val propertiesBytes = strictProperties { extraProperties.encodeToByteArray(throwOnInvalidSequence = true) }
        return try {
            val total = HEADER_BYTES.toLong() + data.size + propertiesBytes.size
            require(total <= PendingSignRequestStore.MAX_PAYLOAD_BYTES)
            ByteBuffer.allocate(total.toInt())
                .putInt(MAGIC)
                .putInt(data.size)
                .putInt(propertiesBytes.size)
                .put(data)
                .put(propertiesBytes)
                .array()
        } finally {
            propertiesBytes.fill(0)
        }
    }

    fun <T> withDecoded(
        payload: ByteArray,
        block: (data: ByteArray, extraProperties: String) -> T,
    ): T {
        require(payload.size >= HEADER_BYTES)
        val buffer = ByteBuffer.wrap(payload)
        require(buffer.int == MAGIC)
        val dataLength = buffer.int
        val propertiesLength = buffer.int
        // Direct adapter callers may supply a full-size document plus its envelope.
        val componentBound = 0..PendingSignRequestStore.MAX_PAYLOAD_BYTES
        require(dataLength in componentBound && propertiesLength in componentBound)
        require(HEADER_BYTES.toLong() + dataLength + propertiesLength == payload.size.toLong())

        val data = ByteArray(dataLength)
        val propertiesBytes = ByteArray(propertiesLength)
        return try {
            buffer.get(data)
            buffer.get(propertiesBytes)
            val properties = strictProperties { propertiesBytes.decodeToString(throwOnInvalidSequence = true) }
            block(data, properties)
        } finally {
            data.fill(0)
            propertiesBytes.fill(0)
        }
    }
    private inline fun <T> strictProperties(read: () -> T): T = try {
        read()
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("Invalid MiniApplet properties encoding")
    }
}
