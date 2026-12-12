package dev.junta.firmamobile.vaultindex

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Value semantics for the full tag. Never hand the array or a mutable buffer to a consumer. */
internal class VaultTag(bytes: ByteArray) : Comparable<VaultTag> {
    private val data = ByteBuffer.wrap(bytes.copyOf()).asReadOnlyBuffer()

    init {
        require(bytes.size == SIZE)
    }

    fun writeTo(destination: ByteBuffer) {
        destination.put(data.duplicate())
    }

    override fun compareTo(other: VaultTag): Int = data.compareTo(other.data)

    override fun equals(other: Any?): Boolean = other is VaultTag && data == other.data

    override fun hashCode(): Int = data.hashCode()

    companion object {
        const val SIZE = 32
    }
}

/**
 * One instance per operation, never shared between threads or retained by a snapshot.
 * One use of the caller's key (possibly non-exportable) derives a working key scoped to
 * this vault. Never request the encoding of a provider-held key: the caller must
 * enforce strength and usage policies when creating non-exportable keys.
 */
internal class VaultTags(key: SecretKey, vaultId: UUID) {
    private val mac: Mac

    init {
        require(key.algorithm.equals(ALGORITHM, ignoreCase = true))
        if (key is SecretKeySpec) {
            val copy = key.encoded
            try {
                require(copy.size >= VaultTag.SIZE)
            } finally {
                copy.fill(0)
            }
        } else {
            require(key.format == null)
        }
        val root = Mac.getInstance(ALGORITHM).apply { init(key) }
        val context = ByteBuffer.allocate(ID_SIZE).writeId(vaultId).array()
        val working = root.frame(DERIVE, context)
        try {
            mac = Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(working, ALGORITHM)) }
        } finally {
            working.fill(0)
        }
    }

    fun binding(): ByteArray = mac.frame(BIND, byteArrayOf())

    fun checkBinding(expected: ByteArray) {
        require(MessageDigest.isEqual(binding(), expected))
    }

    fun seal(body: ByteArray): ByteArray = mac.frame(SNAPSHOT, body)

    fun word(text: String): VaultTag = tag(WORD, text)

    fun gram(text: String): VaultTag = tag(GRAM, text)

    private fun tag(domain: Byte, text: String): VaultTag {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try {
            VaultTag(mac.frame(domain, bytes))
        } finally {
            bytes.fill(0)
        }
    }

    private fun Mac.frame(domain: Byte, payload: ByteArray): ByteArray {
        update(PREFIX)
        update(domain)
        update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(payload.size).array())
        return doFinal(payload)
    }

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        val PREFIX = "FirmaMobile/vaultindex/v1:".toByteArray(Charsets.US_ASCII)
        const val DERIVE: Byte = 1
        const val BIND: Byte = 2
        const val SNAPSHOT: Byte = 3
        const val WORD: Byte = 4
        const val GRAM: Byte = 5
    }
}

internal const val ID_SIZE = 2 * Long.SIZE_BYTES

internal fun ByteBuffer.writeId(id: UUID): ByteBuffer = putLong(id.mostSignificantBits).putLong(id.leastSignificantBits)
