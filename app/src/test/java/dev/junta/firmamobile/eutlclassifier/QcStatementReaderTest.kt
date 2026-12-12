package dev.junta.firmamobile.eutlclassifier

import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.BERSequence
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERPrintableString
import org.bouncycastle.asn1.DERSequence
import org.junit.Assert.assertEquals
import org.junit.Test

class QcStatementReaderTest {
    @Test
    fun complianceWithoutTypeMeansSignatureButTypeAloneIsNotCompliance() {
        assertEquals(QcClaims(Purpose.SIGNATURE, compliant = true), read(compliance))
        assertEquals(QcClaims(Purpose.SEAL), read(qcType(2)))
        assertEquals(QcClaims(Purpose.WEBSITE, true, true), read(compliance, device, qcType(3)))
        assertEquals(QcClaims(), QcStatementReader.read(null))
        assertEquals(QcIssue.UNKNOWN_TYPE, read(compliance, qcType(77)).issue)
    }

    @Test
    fun foreignLegislationMustNotBeReadAsEuComplianceOrAnEuDevice() {
        val country = DERSequence(DERPrintableString("CH"))
        for (number in listOf(7, 9)) {
            val claims = read(compliance, device, statement(number, country))
            assertEquals(QcIssue.OTHER_LEGISLATION, claims.issue)
        }
    }

    @Test
    fun rejectsDuplicateOrConflictingClaimsRatherThanSelectingFirstOrLast() {
        val doubleType = statement(6, DERSequence(arrayOf(typeOid(1), typeOid(2))))
        assertEquals(QcIssue.DUPLICATE, read(compliance, compliance).issue)
        assertEquals(QcIssue.DUPLICATE, read(qcType(1), qcType(2)).issue)
        assertEquals(QcIssue.MALFORMED, read(doubleType).issue)
        assertEquals(QcIssue.MALFORMED, read(statement(4, DERNull.INSTANCE)).issue)
        assertEquals(QcIssue.MALFORMED, read(statement(1, DERNull.INSTANCE)).issue)
        assertEquals(QcIssue.MALFORMED, read(statement(6, typeOid(1))).issue)
        assertEquals(QcIssue.MALFORMED, read(statement(6)).issue)
        assertEquals(QcIssue.MALFORMED, read(DERSequence()).issue)
        assertEquals(QcIssue.MALFORMED, read(ASN1Integer(1)).issue)
    }

    @Test
    fun rejectsEveryTruncatedPrefixTrailingBytesBerAndOversizedInput() {
        val raw = DERSequence(arrayOf(compliance, device)).encoded
        val wrapped = DEROctetString(raw).encoded
        for (size in wrapped.indices) {
            assertEquals(QcIssue.MALFORMED, QcStatementReader.read(wrapped.copyOf(size)).issue)
        }
        val indefinite = BERSequence(arrayOf(compliance, device)).encoded
        for (bytes in listOf(wrapped + 0, DEROctetString(raw + 0).encoded, DEROctetString(indefinite).encoded)) {
            assertEquals(QcIssue.MALFORMED, QcStatementReader.read(bytes).issue)
        }
        assertEquals(QcIssue.LIMIT, QcStatementReader.read(ByteArray(8_193)).issue)
        assertEquals(QcIssue.LIMIT, read(*Array(33) { statement(100 + it) }).issue)
    }

    @Test
    fun randomOrderDoesNotChangeEvidenceOrLetAnUnrecognisedStatementQualify() {
        val random = Random(14_031)
        repeat(1_024) {
            val signed = random.nextBoolean()
            val hasDevice = random.nextBoolean()
            val qualified = random.nextBoolean()
            val ordered = buildList {
                add(qcType(if (signed) 1 else 2))
                if (hasDevice) add(device)
                if (qualified) add(compliance)
            }
            val expected = QcClaims(if (signed) Purpose.SIGNATURE else Purpose.SEAL, qualified, hasDevice)
            assertEquals(expected, read(*ordered.shuffled(random).toTypedArray()))
            val unknown = statement(100 + it, DERNull.INSTANCE)
            val changed = (ordered + listOf(unknown)).shuffled(random)
            assertEquals(QcIssue.UNSUPPORTED_STATEMENT, read(*changed.toTypedArray()).issue)
        }
    }

    private fun read(vararg statements: ASN1Encodable) =
        QcStatementReader.read(DEROctetString(DERSequence(statements).encoded).encoded)
}

internal val compliance = statement(1)
internal val device = statement(4)
internal fun qcType(number: Int) = statement(6, DERSequence(typeOid(number)))
private fun typeOid(number: Int) = ASN1ObjectIdentifier("0.4.0.1862.1.6.$number")

internal fun statement(number: Int, vararg values: ASN1Encodable): DERSequence =
    DERSequence(arrayOf(ASN1ObjectIdentifier("0.4.0.1862.1.$number"), *values))
