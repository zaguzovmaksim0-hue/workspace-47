package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.verification.OfflineCmsDer
import java.io.IOException
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.x509.qualified.ETSIQCObjectIdentifiers as Qc

internal enum class Purpose { SIGNATURE, SEAL, WEBSITE, TIME_STAMP, UNKNOWN }

internal enum class QcIssue {
    MALFORMED, DUPLICATE, LIMIT, OTHER_LEGISLATION, UNKNOWN_TYPE, UNSUPPORTED_STATEMENT,
    CRITICAL_STATEMENT, INCOMPATIBLE_USAGE,
}

/** Claims, not a statement of trust. No subject identifiers or certificate contents are retained. */
internal data class QcClaims(
    val purpose: Purpose = Purpose.UNKNOWN,
    val compliant: Boolean = false,
    val device: Boolean = false,
    val issue: QcIssue? = null,
    val limit: QcLimitValue? = null,
    /** A legacy restricted profile, not general-purpose document-signing authorization. */
    val restrictedEku: Boolean = false,
)

/** ETSI EN 319 412-5 V2.6.1 §§4–5 and Annex B. Input is the X509Extension-wrapped OCTET STRING. */
internal object QcStatementReader {
    private const val MAX_EXTENSION_BYTES = 8_192
    private const val MAX_STATEMENTS = 32
    private val deviceLegislation = ASN1ObjectIdentifier("0.4.0.1862.1.9")

    fun read(extension: ByteArray?): QcClaims = when {
        extension == null -> QcClaims()
        extension.size > MAX_EXTENSION_BYTES -> QcClaims(issue = QcIssue.LIMIT)
        else -> try {
            val outer = der(extension)
            require(outer is ASN1OctetString)
            val statements = der(outer.octets)
            require(statements is ASN1Sequence && statements.size() > 0)
            if (statements.size() > MAX_STATEMENTS) QcClaims(issue = QcIssue.LIMIT) else collect(statements)
        } catch (_: IOException) {
            QcClaims(issue = QcIssue.MALFORMED)
        } catch (_: IllegalArgumentException) {
            QcClaims(issue = QcIssue.MALFORMED)
        }
    }

    private fun der(bytes: ByteArray): ASN1Primitive {
        require(OfflineCmsDer.hasSafeNesting(bytes))
        val value = ASN1Primitive.fromByteArray(bytes)
        require(bytes.contentEquals(value.getEncoded(ASN1Encoding.DER)))
        return value
    }

    private fun collect(statements: ASN1Sequence): QcClaims {
        val byId = mutableMapOf<ASN1ObjectIdentifier, ASN1Sequence>()
        for (entry in statements) {
            require(entry is ASN1Sequence && entry.size() in 1..2)
            val id = entry.getObjectAt(0)
            require(id is ASN1ObjectIdentifier)
            if (byId.put(id, entry) != null) return QcClaims(issue = QcIssue.DUPLICATE)
        }
        return interpret(byId)
    }

    private fun interpret(entries: Map<ASN1ObjectIdentifier, ASN1Sequence>): QcClaims {
        val issue = entries.mapNotNull { (id, entry) -> inspect(id, entry) }.minByOrNull { it.ordinal }
        val qualified = Qc.id_etsi_qcs_QcCompliance in entries
        val type = entries[Qc.id_etsi_qcs_QcType]
        val purpose = when {
            issue != null -> Purpose.UNKNOWN
            type != null -> purposeOf(type.getObjectAt(1))
            qualified -> Purpose.SIGNATURE // Table 1: default only with QcCompliance.
            else -> Purpose.UNKNOWN
        }
        if (issue != null) return QcClaims(issue = issue)
        val limit = entries[Qc.id_etsi_qcs_LimiteValue]?.let { monetaryLimit(it.getObjectAt(1)) }
        return QcClaims(purpose, qualified, Qc.id_etsi_qcs_QcSSCD in entries, limit = limit)
    }

    private fun inspect(id: ASN1ObjectIdentifier, statement: ASN1Sequence): QcIssue? {
        val info = statement.takeIf { it.size() == 2 }?.getObjectAt(1)
        return when (id) {
            Qc.id_etsi_qcs_QcCompliance, Qc.id_etsi_qcs_QcSSCD -> QcIssue.MALFORMED.takeIf { info != null }
            Qc.id_etsi_qcs_LimiteValue -> QcIssue.MALFORMED.takeIf { info == null }
            Qc.id_etsi_qcs_QcType -> QcIssue.UNKNOWN_TYPE.takeIf { purposeOf(info) == Purpose.UNKNOWN }
            Qc.id_etsi_qcs_QcCClegislation, deviceLegislation -> QcIssue.OTHER_LEGISLATION
            else -> ancillaryIssue(id, info)
        }
    }

    private fun purposeOf(info: ASN1Encodable?): Purpose {
        require(info is ASN1Sequence && info.size() == 1)
        val oid = info.getObjectAt(0)
        require(oid is ASN1ObjectIdentifier)
        return when (oid) {
            Qc.id_etsi_qct_esign -> Purpose.SIGNATURE
            Qc.id_etsi_qct_eseal -> Purpose.SEAL
            Qc.id_etsi_qct_web -> Purpose.WEBSITE
            else -> Purpose.UNKNOWN
        }
    }
}
