package dev.junta.firmamobile.certificate.dnie

import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.macs.CMac
import org.bouncycastle.crypto.modes.CBCBlockCipher
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV

@Suppress("MagicNumber") // Standard KDF purpose counters.
internal enum class PaceKey(val counter: Byte) { ENCRYPT(1), AUTHENTICATE(2), PASSWORD(3) }

internal object PaceCrypto {
    const val BLOCK = 16
    const val TOKEN = 8

    /** ICAO Doc 9303-11 §9.7: SHA-1 is mandated here only for the AES-128 KDF, not for signatures. */
    fun derive(secret: ByteArray, key: PaceKey): ByteArray {
        val digest = SHA1Digest()
        digest.update(secret, 0, secret.size)
        digest.update(byteArrayOf(0, 0, 0, key.counter), 0, Int.SIZE_BYTES)
        return ByteArray(digest.digestSize).wiping {
            digest.doFinal(it, 0)
            it.copyOf(BLOCK)
        }
    }

    fun crypt(encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        expectDnie(key.size == BLOCK && iv.size == BLOCK && data.isNotEmpty() && data.size % BLOCK == 0)
        val cipher = CBCBlockCipher.newInstance(AESEngine.newInstance())
        val params = KeyParameter(key)
        try {
            cipher.init(encrypt, ParametersWithIV(params, iv))
            return ByteArray(data.size).also { result ->
                for (offset in data.indices step BLOCK) cipher.processBlock(data, offset, result, offset)
            }
        } finally {
            params.key.fill(0)
            cipher.reset()
        }
    }

    fun mac(key: ByteArray, data: ByteArray): ByteArray {
        val cmac = CMac(AESEngine.newInstance(), TOKEN * Byte.SIZE_BITS)
        val params = KeyParameter(key)
        try {
            cmac.init(params)
            cmac.update(data, 0, data.size)
            return ByteArray(TOKEN).also { cmac.doFinal(it, 0) }
        } finally {
            params.key.fill(0)
            cmac.reset()
        }
    }

    @Suppress("MagicNumber") // Authentication token 7F49: protocol OID and point.
    fun token(key: ByteArray, peer: ByteArray): ByteArray {
        val oid = DnieTlv.encode(0x06, DnieProfile.mechanism)
        val point = DnieTlv.encode(0x86, peer)
        return (byteArrayOf(0x7f) + DnieTlv.encode(0x49, oid + point)).wiping { mac(key, it) }
    }
}
