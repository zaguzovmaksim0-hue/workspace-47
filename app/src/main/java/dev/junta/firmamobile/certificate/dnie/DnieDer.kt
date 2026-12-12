package dev.junta.firmamobile.certificate.dnie

import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive

/** Bound hostile nested structures before the X.509 provider parses them. */
internal object DnieDer {
    private const val LIMIT = 8192
    private const val MAX_DEPTH = 24
    private const val MAX_NODES = 1024
    private const val TAG_MASK = 0x1f
    private const val CONSTRUCTED = 0x20

    fun parse(bytes: ByteArray): ASN1Primitive {
        expectDnie(bytes.size in 1..LIMIT)
        inspect(DnieTlv(bytes), 0, MAX_NODES)
        val primitive = ASN1Primitive.fromByteArray(bytes)
        primitive.getEncoded(ASN1Encoding.DER).wiping { expectDnie(bytes.contentEquals(it)) }
        return primitive
    }

    private fun inspect(fields: DnieTlv, depth: Int, remaining: Int): Int {
        expectDnie(depth <= MAX_DEPTH)
        var budget = remaining
        while (fields.left > 0) {
            val tag = fields.peek()
            budget--
            expectDnie(budget >= 0 && tag != 0 && tag and TAG_MASK != TAG_MASK)
            if (tag and CONSTRUCTED != 0) {
                budget = inspect(fields.nested(tag), depth + 1, budget)
            } else {
                fields.skip(tag)
            }
        }
        return budget
    }
}
