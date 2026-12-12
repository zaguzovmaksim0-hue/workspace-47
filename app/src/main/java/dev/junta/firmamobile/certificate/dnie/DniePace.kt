package dev.junta.firmamobile.certificate.dnie

import java.security.SecureRandom
import org.bouncycastle.math.ec.ECPoint

/**
 * One explicit CAN presentation. The resulting secure channel is for public files only.
 * A PACE success authenticates knowledge of the CAN, not issuer, identity or PIN.
 */
internal class DniePace(private val random: SecureRandom = SecureRandom()) {
    fun <T> read(link: DnieLink, can: ByteArray, read: (DnieFiles) -> T): T = can.wiping {
        link.use {
            expectDnie(can.size == CAN_LENGTH && can.all { it in DIGITS }, DnieFailure.Reason.ACCESS_FAILED)
            DnieCardAccess.verify(link)
            expectDnie(link.exchange(setAuthentication(), DnieFailure.Reason.ACCESS_FAILED).isEmpty())
            val base = nonce(link, can).wiping { map(link, it) }
            agree(link, base, read)
        }
    }

    private fun nonce(link: DnieLink, can: ByteArray): ByteArray {
        val encrypted = authenticate(link, NONCE, byteArrayOf())
        expectDnie(encrypted.size == PaceCrypto.BLOCK)
        return PaceCrypto.derive(can, PaceKey.PASSWORD).wiping { key ->
            can.fill(0)
            PaceCrypto.crypt(false, key, ByteArray(PaceCrypto.BLOCK), encrypted)
        }
    }

    private fun map(link: DnieLink, nonce: ByteArray): ECPoint {
        val first = PaceCurve.scalar(random)
        val local = PaceCurve.generator.multiply(first).getEncoded(false)
        val peer = PaceCurve.peer(authenticate(link, MAPPING, local), local)
        return PaceCurve.map(nonce, first, peer)
    }

    private fun <T> agree(link: DnieLink, generator: ECPoint, read: (DnieFiles) -> T): T {
        val second = PaceCurve.scalar(random)
        val local = generator.multiply(second).getEncoded(false)
        val remote = authenticate(link, AGREEMENT, local)
        val peer = PaceCurve.peer(remote, local)
        return DnieChannel.authenticated(
            link, PaceCurve.shared(second, peer), PacePoints(local, remote),
            exchange = { token -> authenticate(link, TOKEN, token) },
            read = read,
        )
    }

    private fun authenticate(link: DnieLink, responseTag: Int, value: ByteArray): ByteArray {
        val content = if (responseTag == NONCE) byteArrayOf() else DnieTlv.encode(responseTag - 1, value)
        val envelope = DnieTlv.encode(DYNAMIC, content)
        val cla: Byte = if (responseTag == TOKEN) 0 else CHAINED
        val command = byteArrayOf(cla, GENERAL_AUTHENTICATE.toByte(), 0, 0, envelope.size.toByte()) + envelope + 0
        return link.exchange(command, DnieFailure.Reason.ACCESS_FAILED).wiping {
            DnieTlv(DnieTlv(it).only(DYNAMIC)).only(responseTag)
        }
    }

    @Suppress("MagicNumber") // MSE:Set AT, CAN reference 02, domain 0D (Spanish CTT CardAccess).
    private fun setAuthentication(): ByteArray {
        val reference = DnieTlv.encode(0x80, DnieProfile.mechanism) +
            DnieTlv.encode(0x83, byteArrayOf(2)) + DnieTlv.encode(0x84, byteArrayOf(0x0d))
        return byteArrayOf(0, 0x22, 0xc1.toByte(), 0xa4.toByte(), reference.size.toByte()) + reference
    }

    private companion object {
        const val CAN_LENGTH = 6
        val DIGITS = '0'.code.toByte()..'9'.code.toByte()
        const val NONCE = 0x80
        const val MAPPING = 0x82
        const val AGREEMENT = 0x84
        const val TOKEN = 0x86
        const val DYNAMIC = 0x7c
        const val CHAINED: Byte = 0x10
        const val GENERAL_AUTHENTICATE = 0x86
    }
}
