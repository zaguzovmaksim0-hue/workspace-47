package dev.junta.firmamobile.vaultindex

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.spec.SecretKeySpec

class VaultTagsTest {
    private val key = newVaultKey()
    private val id = UUID.randomUUID()

    @Test
    fun independentRfc2104ReferenceCoversDomainsLengthAndWorkingKey() {
        // Known SHA-256 answer anchors the independent RFC 2104 construction below.
        val known = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(known, digest("abc".toByteArray()).joinToString("") { "%02x".format(it) })
        val idBytes = id.toString().replace("-", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val working = hmac(key.encoded, frame(1, idBytes))
        val tags = VaultTags(key, id)
        val term = "año".toByteArray()
        assertArrayEquals(hmac(working, frame(2, byteArrayOf())), tags.binding())
        assertArrayEquals(hmac(working, frame(3, term)), tags.seal(term))
        assertEquals(VaultTag(hmac(working, frame(4, term))), tags.word("año"))
        assertEquals(VaultTag(hmac(working, frame(5, term))), tags.gram("año"))
        working.fill(0)
    }

    @Test
    fun tagsNeverBridgePurposesKeysOrVaults() {
        val tags = VaultTags(key, id)
        val word = tags.word("iva")
        assertNotEquals(word, tags.gram("iva"))
        assertNotEquals(word, VaultTag(tags.seal("iva".toByteArray())))
        assertNotEquals(word, VaultTags(key, UUID.randomUUID()).word("iva"))
        assertNotEquals(word, VaultTags(newVaultKey(), id).word("iva"))
        assertEquals(word, VaultTags(key, id).word("iva"))
    }

    @Test
    fun tagDefensivelyCopiesAndRepeatedReadsDoNotAdvanceItsCursor() {
        val raw = VaultTags(key, id).binding()
        val expected = raw.copyOf()
        val tag = VaultTag(raw)
        raw.fill(0)
        repeat(2) {
            val output = ByteBuffer.allocate(expected.size)
            tag.writeTo(output)
            assertArrayEquals(expected, output.array())
        }
        assertThrows(IllegalArgumentException::class.java) { VaultTag(expected.copyOf(31)) }
    }

    @Test
    fun rejectsShortSoftwareKeysAndEncryptionKeysWithoutChangingValidKeys() {
        val short = SecretKeySpec(key.encoded.copyOf(16), "HmacSHA256")
        assertThrows(IllegalArgumentException::class.java) { VaultIndex.empty(short) }
        val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThrows(IllegalArgumentException::class.java) { VaultIndex.empty(aes) }
        val expected = key.encoded
        VaultIndex.empty(key).add(key, "Documento")
        assertArrayEquals(expected, key.encoded)
    }

    @Test
    fun snapshotsDoNotRevealTermOrderOrRepetitionWithinARecord() {
        val first = VaultIndex.empty(key).add(key, "Ahorro Anual")
        val next = first.index.replace(key, first.id, "anual AHORRO ahorro")
        assertArrayEquals(first.index.encode(key), next.encode(key))
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    // All test keys are generated at runtime; no key fixtures, even for expected values.
    private fun hmac(material: ByteArray, message: ByteArray): ByteArray {
        val block = material.copyOf(64)
        fun pad(mask: Int) = ByteArray(block.size) { (block[it].toInt() xor mask).toByte() }
        return digest(pad(0x5c) + digest(pad(0x36) + message))
    }

    private fun frame(purpose: Int, payload: ByteArray): ByteArray {
        val stream = ByteArrayOutputStream()
        DataOutputStream(stream).use {
            it.writeBytes("FirmaMobile/vaultindex/v1:")
            it.writeByte(purpose)
            it.writeInt(payload.size)
            it.write(payload)
        }
        return stream.toByteArray()
    }
}
