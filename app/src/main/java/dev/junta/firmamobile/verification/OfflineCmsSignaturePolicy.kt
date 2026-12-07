package dev.junta.firmamobile.verification

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Null
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1IA5String

/** Integrity-only validation of policy identifiers; no policy trust is inferred. */
internal object OfflineCmsSignaturePolicy {
    private const val MAX_QUALIFIERS = 8
    private val digestLengths = mapOf(
        "1.3.14.3.2.26" to 20,
        "2.16.840.1.101.3.4.2.1" to 32,
        "2.16.840.1.101.3.4.2.2" to 48,
        "2.16.840.1.101.3.4.2.3" to 64,
    )

    fun validate(value: ASN1Encodable) {
        if (value.toASN1Primitive() is ASN1Null) return
        val fields = ASN1Sequence.getInstance(value)
        require(fields.size() in 2..3)
        ASN1ObjectIdentifier.getInstance(fields.getObjectAt(0))
        val hash = ASN1Sequence.getInstance(fields.getObjectAt(1))
        require(hash.size() == 2)
        val algorithm = ASN1Sequence.getInstance(hash.getObjectAt(0))
        require(algorithm.size() in 1..2)
        val oid = ASN1ObjectIdentifier.getInstance(algorithm.getObjectAt(0)).id
        require(algorithm.size() == 1 || algorithm.getObjectAt(1).toASN1Primitive() is ASN1Null)
        val length = digestLengths[oid]
        val digest = ASN1OctetString.getInstance(hash.getObjectAt(1)).octets
        require(digest.isNotEmpty() && (length == null || digest.size == length))
        val qualifiersSupported = fields.size() != 3 ||
            validateQualifiers(ASN1Sequence.getInstance(fields.getObjectAt(2)))
        if (length == null || !qualifiersSupported) throw OfflineCmsUnsupportedPolicyException()
    }

    private fun validateQualifiers(qualifiers: ASN1Sequence): Boolean {
        require(qualifiers.size() in 1..MAX_QUALIFIERS)
        var supported = true
        for (index in 0 until qualifiers.size()) {
            if (!validateQualifier(ASN1Sequence.getInstance(qualifiers.getObjectAt(index)))) supported = false
        }
        return supported
    }

    private fun validateQualifier(qualifier: ASN1Sequence): Boolean {
        require(qualifier.size() == 2)
        if (ASN1ObjectIdentifier.getInstance(qualifier.getObjectAt(0)).id != "1.2.840.113549.1.9.16.5.1") {
            return false
        }
        val uri = ASN1IA5String.getInstance(qualifier.getObjectAt(1)).string
        require(uri.length in 1..2048 && uri.all { it.code in 0x21..0x7e })
        val parsed = java.net.URI(uri)
        require(parsed.isAbsolute && parsed.host != null && parsed.rawUserInfo == null &&
            parsed.scheme.lowercase(java.util.Locale.ROOT) in setOf("http", "https"))
        return true
    }
}
