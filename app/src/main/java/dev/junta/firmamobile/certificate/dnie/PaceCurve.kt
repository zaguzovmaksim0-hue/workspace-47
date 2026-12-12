package dev.junta.firmamobile.certificate.dnie

import java.math.BigInteger
import java.security.SecureRandom
import org.bouncycastle.asn1.teletrust.TeleTrusTNamedCurves
import org.bouncycastle.math.ec.ECPoint

internal object PaceCurve {
    private const val SCALAR_BYTES = 32
    private const val POINT_BYTES = 1 + 2 * SCALAR_BYTES
    private const val UNCOMPRESSED: Byte = 4
    private val domain = TeleTrusTNamedCurves.getByName("brainpoolP256r1")
    val generator: ECPoint get() = domain.g

    fun scalar(random: SecureRandom): BigInteger = ByteArray(SCALAR_BYTES).wiping { bytes ->
        var value: BigInteger
        do {
            random.nextBytes(bytes)
            value = BigInteger(1, bytes)
        } while (value.signum() == 0 || value >= domain.n)
        value
    }

    /** Reject infinity, reflection, alternative encodings and points outside the cofactor-one group. */
    fun peer(encoded: ByteArray, local: ByteArray): ECPoint {
        expectDnie(encoded.size == POINT_BYTES && encoded.first() == UNCOMPRESSED)
        expectDnie(!encoded.contentEquals(local))
        val point = try {
            domain.curve.decodePoint(encoded)
        } catch (_: IllegalArgumentException) {
            throw DnieFailure()
        }
        expectDnie(!point.isInfinity && point.isValid)
        return point
    }

    fun map(nonce: ByteArray, scalar: BigInteger, chip: ECPoint): ECPoint {
        val mapped = generator.multiply(BigInteger(1, nonce)).add(chip.multiply(scalar))
        expectDnie(!mapped.isInfinity)
        return mapped
    }

    fun shared(scalar: BigInteger, chip: ECPoint): ByteArray {
        val result = chip.multiply(scalar).normalize()
        expectDnie(!result.isInfinity)
        return result.affineXCoord.encoded
    }
}
