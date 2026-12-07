package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineCmsSignaturePolicyTest {
    private val fixture = OfflineCadesFixtures()

    @Test
    fun acceptsImpliedAndMultipleQualifiers() {
        assertBoth(OfflineCmsStatus.VERIFIED, DERNull.INSTANCE)
        assertBoth(OfflineCmsStatus.VERIFIED, policy(qualifiers = arrayOf(uri(1), uri(2))))
    }

    @Test
    fun unsupportedPolicyDoesNotMaskTampering() {
        listOf(policy(digest = UNKNOWN), policy(qualifiers = arrayOf(unknownQualifier()))).forEach {
            assertBoth(OfflineCmsStatus.UNSUPPORTED, it)
            assertTampered(it)
        }
    }

    @Test
    fun malformedPolicyTakesPrecedenceOverUnsupportedFields() {
        val malformed = arrayOf(
            ASN1Integer(1),
            policy(hash = byteArrayOf(1)),
            policy(qualifiers = emptyArray()),
            policy(qualifiers = Array(MAX_QUALIFIERS + 1) { uri(it) }),
            policy(digest = UNKNOWN, qualifiers = arrayOf(ASN1Integer(1))),
            policy(qualifiers = arrayOf(unknownQualifier(), ASN1Integer(1))),
            policy(qualifiers = arrayOf(fixture.sequence(URI, DERIA5String("relative")))),
        )
        malformed.forEach { assertBoth(OfflineCmsStatus.INVALID, it) }
    }

    @Test
    fun seededQualifierCountsAndPolicyDigestBytesPreserveClassification() {
        val random = Random(SEED)
        for (count in 1..MAX_QUALIFIERS) {
            val qualifiers = Array(count) { uri(random.nextInt()) }
            val hash = random.nextBytes(HASH_BYTES)
            assertBoth(OfflineCmsStatus.VERIFIED, policy(hash = hash, qualifiers = qualifiers))
            assertBoth(OfflineCmsStatus.INVALID, policy(hash = hash.copyOf(HASH_BYTES - 1), qualifiers = qualifiers))
            val unsupported = policy(hash = hash, qualifiers = qualifiers + unknownQualifier())
            val expected = if (count == MAX_QUALIFIERS) OfflineCmsStatus.INVALID else OfflineCmsStatus.UNSUPPORTED
            assertBoth(expected, unsupported)
            assertTampered(unsupported)
        }
    }

    @Test
    fun invalidLaterPdfRevisionTakesPrecedenceOverUnsupportedEarlierRevision() {
        val first = OfflinePadesVerifierTest.signedPdf(policy = policy(digest = UNKNOWN))
        val second = OfflinePadesVerifierTest.signedPdf(previous = first, wrongCertificateDigest = true)
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(second).status)
    }

    private fun assertBoth(expected: OfflineCmsStatus, value: ASN1Encodable) {
        val cms = fixture.signed(fixture.attribute(PKCSObjectIdentifiers.id_aa_ets_sigPolicyId, value))
        assertEquals(expected, OfflineCmsVerifier.verify(cms).status)
        val display = OfflineCmsVerifier.verifyForDisplay(cms, null)
        assertEquals(expected, display.status)
        if (expected == OfflineCmsStatus.UNSUPPORTED) {
            assertEquals(0, display.verifiedSigners)
            assertEquals(emptyList<OfflineDocumentSignature>(), display.displaySigners)
        }
        val pdf = OfflinePadesVerifierTest.signedPdf(policy = value)
        assertEquals(expected, OfflinePadesVerifier.verify(pdf).status)
    }

    private fun assertTampered(value: ASN1Encodable) {
        val cms = fixture.signed(fixture.attribute(PKCSObjectIdentifiers.id_aa_ets_sigPolicyId, value))
        val changed = OfflineCmsSignerInfoFixtures.tamperSignature(cms)
        assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(changed).status)
        assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verifyForDisplay(changed, null).status)
        val pdf = OfflinePadesVerifierTest.signedPdf(policy = value)
        val offset = pdf.toString(Charsets.US_ASCII).indexOf("synthetic")
        pdf[offset] = 'S'.code.toByte()
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(pdf).status)
    }

    private fun policy(
        digest: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha256,
        hash: ByteArray = ByteArray(HASH_BYTES),
        qualifiers: Array<ASN1Encodable>? = null,
    ): DERSequence = fixture.sequence(
        *listOfNotNull(
            POLICY,
            fixture.sequence(fixture.sequence(digest), DEROctetString(hash)),
            qualifiers?.let { DERSequence(it) },
        ).toTypedArray(),
    )

    private fun uri(id: Int): ASN1Encodable = fixture.sequence(URI, DERIA5String("https://example.invalid/$id"))

    private fun unknownQualifier(): ASN1Encodable = fixture.sequence(UNKNOWN, DERNull.INSTANCE)

    private companion object {
        const val SEED = 20261207
        const val HASH_BYTES = 32
        const val MAX_QUALIFIERS = 8
        val POLICY = ASN1ObjectIdentifier("1.2.3.4")
        val UNKNOWN = ASN1ObjectIdentifier("1.2.3.5")
        val URI = ASN1ObjectIdentifier("1.2.840.113549.1.9.16.5.1")
    }
}
