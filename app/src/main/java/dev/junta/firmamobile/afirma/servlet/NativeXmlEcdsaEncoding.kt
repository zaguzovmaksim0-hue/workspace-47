package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SoftwareEcCurvePolicy
import dev.junta.firmamobile.signing.ecAlgorithm
import java.math.BigInteger
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence

internal object NativeXmlEcdsaEncoding {
    private const val BITS_PER_BYTE = 8

    fun toXml(der: ByteArray, algorithm: SigningAlgorithm): ByteArray {
        val ec = algorithm.ecAlgorithm() ?: return der
        val order = SoftwareEcCurvePolicy.parameters(ec).order
        val width = (order.bitLength() + BITS_PER_BYTE - 1) / BITS_PER_BYTE
        val sequence = ASN1Sequence.getInstance(der)
        require(sequence.size() == 2 && sequence.getEncoded("DER").contentEquals(der))
        return ByteArray(width * 2).also { result ->
            for (index in 0..1) {
                val value = ASN1Integer.getInstance(sequence.getObjectAt(index)).value
                require(value.signum() > 0 && value < order)
                val bytes = value.toByteArray()
                val count = minOf(width, bytes.size)
                bytes.copyInto(result, (index + 1) * width - count, bytes.size - count)
            }
        }
    }

    fun toDer(xml: ByteArray, algorithm: SigningAlgorithm): ByteArray {
        val ec = algorithm.ecAlgorithm() ?: return xml
        val order = SoftwareEcCurvePolicy.parameters(ec).order
        val width = (order.bitLength() + BITS_PER_BYTE - 1) / BITS_PER_BYTE
        require(xml.size == 2 * width)
        val integers = Array(2) { index ->
            val value = BigInteger(1, xml.copyOfRange(index * width, (index + 1) * width))
            require(value.signum() > 0 && value < order)
            ASN1Integer(value)
        }
        return DERSequence(integers).getEncoded("DER")
    }
}
