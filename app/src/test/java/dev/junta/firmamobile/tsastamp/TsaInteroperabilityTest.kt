package dev.junta.firmamobile.tsastamp

import dev.junta.firmamobile.tsastamp.TsaCheck.IntegrityOnly
import dev.junta.firmamobile.tsastamp.TsaCheck.Rejected
import java.math.BigInteger
import org.bouncycastle.asn1.ASN1Boolean
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.BERSequence
import org.bouncycastle.asn1.DERPrintableString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.cmp.PKIStatus
import org.bouncycastle.asn1.cmp.PKIStatusInfo
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.tsp.Accuracy
import org.bouncycastle.asn1.tsp.TSTInfo
import org.bouncycastle.asn1.tsp.TimeStampResp
import org.bouncycastle.asn1.x500.RDN
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.bouncycastle.cms.CMSSignedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TsaInteroperabilityTest {
    private val tsa = LocalTimeAuthority.ec
    private val imprint = TsaImprint.of("document".toByteArray())
    private val request = imprint.request("1.2.3.4")
    private val printed = X500Name(arrayOf(RDN(BCStyle.CN, DERPrintableString("Local test clock"))))

    @Test
    fun subjectAcceptsEquivalentPrintableStringButNotAnotherNameOrNameType() {
        assertFalse(printed.encoded.contentEquals(tsa.certificate.subject.encoded))
        assertTrue(request.verifyToken(tsa.sign(request, name = GeneralName(printed))) is IntegrityOnly)
        val other = GeneralName(X500Name("CN=Different clock"))
        val wrongType = GeneralName(GeneralName.uniformResourceIdentifier, "tsa.example.invalid")
        for (name in listOf(other, wrongType)) {
            assertEquals(Rejected.SIGNER, request.verifyToken(tsa.sign(request, name = name)))
        }
    }

    @Test
    fun directorySanPreservesRdnOrderWhileMatchingEquivalentStrings() {
        val alternative = GeneralName(X500Name("O=Example,CN=Other clock"))
        val cert = tsa.issueCertificate(altNames = GeneralNames(alternative))
        val rdns = arrayOf(
            RDN(BCStyle.O, DERPrintableString("Example")),
            RDN(BCStyle.CN, DERPrintableString("Other clock")),
        )
        fun check(name: X500Name) = request.verifyToken(tsa.sign(request, cert, name = GeneralName(name)))
        assertTrue(check(X500Name(rdns)) is IntegrityOnly)
        assertEquals(Rejected.SIGNER, check(X500Name(rdns.reversedArray())))
    }

    @Test
    fun issuerSerialBindsCanonicalIssuerAndActualSerialEvenWithLegacyEssId() {
        val serial = tsa.certificate.serialNumber
        for (legacy in listOf(false, true)) {
            fun check(id: IssuerSerial) = request.verifyToken(tsa.sign(request, legacy = legacy, issuerSerial = id))
            assertTrue(check(IssuerSerial(printed, serial)) is IntegrityOnly)
            assertEquals(Rejected.SIGNER, check(IssuerSerial(printed, serial + BigInteger.ONE)))
            assertEquals(Rejected.SIGNER, check(IssuerSerial(X500Name("CN=Other"), serial)))
            assertEquals(Rejected.SIGNER, check(IssuerSerial(GeneralNames(LocalTimeAuthority.altName), serial)))
        }
    }

    @Test
    fun verifiedExplicitFalseWorksWithAndWithoutAccuracyOrNonceAndKeepsSignedBytes() {
        val accuracy = Accuracy(ASN1Integer(1), null, null)
        for (ordering in listOf(ASN1Boolean.FALSE, ASN1Boolean.TRUE)) {
            for (prefix in listOf(emptyList(), listOf(accuracy))) {
                val token = tsa.sign(request) { it.withOptional(prefix + ordering) }
                assertTrue(request.verifyToken(token) is IntegrityOnly)
                val response = TimeStampResp(PKIStatusInfo(PKIStatus.granted), ContentInfo.getInstance(token))
                assertTrue(request.verifyResponse(response.encoded) is IntegrityOnly)
                val archived = tsa.sign(request, nonce = null) { it.withOptional(prefix + ordering) }
                assertTrue(imprint.verifyArchivedToken(archived) is IntegrityOnly)
                assertEquals(Rejected.NONCE_MISMATCH, request.verifyToken(archived))
                assertEquals(Rejected.SIGNER, request.verifyToken(corruptSignature(token)))
            }
        }
    }

    @Test
    fun evenSignedDuplicateMisplacedAndIndefiniteLengthDefaultsAreRejected() {
        val flag = ASN1Boolean.FALSE
        val duplicate = tsa.sign(request) { it.withOptional(listOf(flag, flag)) }
        val afterNonce = tsa.sign(request) { DERSequence(it.fields() + flag).encoded }
        val indefinite = tsa.sign(request) {
            val sequence = ASN1Sequence.getInstance(it.withOptional(listOf(flag)))
            BERSequence(sequence.toArray()).encoded
        }
        for (token in listOf(duplicate, afterNonce, indefinite)) {
            assertEquals(Rejected.MALFORMED, request.verifyToken(token))
        }
    }

    @Test
    fun invalidSignatureTakesPriorityOverEveryRequestMismatch() {
        val other = TsaImprint.of(byteArrayOf(1)).request()
        val cases = listOf(
            tsa.sign(other) to Rejected.IMPRINT_MISMATCH,
            tsa.sign(request, nonce = BigInteger.ONE) to Rejected.NONCE_MISMATCH,
            tsa.sign(request, policyId = ASN1ObjectIdentifier("1.2.3.5")) to Rejected.POLICY_MISMATCH,
        )
        for ((token, expected) in cases) {
            assertEquals(expected, request.verifyToken(token))
            val corrupted = corruptSignature(token)
            assertEquals(Rejected.SIGNER, request.verifyToken(corrupted))
            val response = TimeStampResp(PKIStatusInfo(PKIStatus.granted), ContentInfo.getInstance(corrupted))
            assertEquals(Rejected.SIGNER, request.verifyResponse(response.encoded))
        }
    }

    private fun TSTInfo.fields() = ASN1Sequence.getInstance(toASN1Primitive()).toArray()

    private fun TSTInfo.withOptional(optional: List<ASN1Encodable>): ByteArray {
        val elements = fields().toMutableList()
        elements.addAll(5, optional)
        return DERSequence(elements.toTypedArray()).encoded
    }

    private fun corruptSignature(token: ByteArray): ByteArray {
        val signature = CMSSignedData(token).signerInfos.signers.single().signature
        val start = (0..token.size - signature.size).single { offset ->
            signature.indices.all { token[offset + it] == signature[it] }
        }
        val last = start + signature.lastIndex
        return token.copyOf().also { it[last] = (it[last].toInt() xor 1).toByte() }
    }
}
