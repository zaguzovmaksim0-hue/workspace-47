package dev.junta.firmamobile.verification

import java.math.BigInteger
import java.security.MessageDigest
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1UTCTime
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.ess.ESSCertID
import org.bouncycastle.asn1.ess.SigningCertificate
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

internal class PadesCmsFixtureAssertions(
    private val time: ASN1Encodable? = null,
    private val withLegacyBinding: Boolean = false,
) {
    fun addTo(vector: ASN1EncodableVector, certificate: X509CertificateHolder) {
        time?.let { vector.add(Attribute(CMSAttributes.signingTime, DERSet(it))) }
        if (withLegacyBinding) {
            val hash = MessageDigest.getInstance("SHA-1").digest(certificate.encoded)
            val binding = SigningCertificate(ESSCertID(hash))
            vector.add(Attribute(PKCSObjectIdentifiers.id_aa_signingCertificate, DERSet(binding)))
        }
    }
}

class OfflineSignedAssertionBoundaryTest {
    @Test fun pdfDetachedOctetsAreNotOtherCmsContentTypes() {
        assertTrue(OfflinePadesVerifier.acceptsSignedContentType(CMSObjectIdentifiers.data.id))
        assertFalse(OfflinePadesVerifier.acceptsSignedContentType(CMSObjectIdentifiers.signedData.id))
        val random = Random(0x54595045)
        repeat(96) {
            val differentType = CMSObjectIdentifiers.data.branch(random.nextInt(1, 100_000).toString())
            assertFalse(OfflinePadesVerifier.acceptsSignedContentType(differentType.id))
        }
    }

    @Test fun legacyEssBindsExactSignerWithoutChangingDocumentDigestOrTrust() {
        val f = OfflineCadesFixtures()
        fun legacy(hash: ByteArray, serial: BigInteger) = f.attribute(
            PKCSObjectIdentifiers.id_aa_signingCertificate,
            f.sequence(f.sequence(f.certId(hash = hash, issuerSerial = f.issuerSerial(serial = serial)))),
        )
        val hash = f.certificateHash("SHA-1")
        val id = legacy(hash, f.certificate.serialNumber)
        OfflineCmsAssertions.assertVerified(f.signed(id))
        OfflineCmsAssertions.assertVerified(f.signed(id, f.binding()))
        val wrongSigner = legacy(hash, f.certificate.serialNumber + BigInteger.ONE)
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(wrongSigner.attrValues.getObjectAt(0), f.certificate)
        }
        val random = Random(0x45535331)
        repeat(96) {
            val other = hash.copyOf()
            val index = random.nextInt(other.size)
            other[index] = (other[index].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
            val different = SigningCertificate(ESSCertID(other))
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsLegacyCertificatePolicy.validate(different, f.certificate)
            }
        }
    }

    @Test fun extraReferencesAndPolicyInformationDoNotIdentifyTheSignerOrClaimTrust() {
        val f = OfflineCadesFixtures()
        val signer = f.certId(hash = f.certificateHash("SHA-1"), issuerSerial = f.issuerSerial())
        val policyId = ASN1ObjectIdentifier("1.2.3.4")
        val qualifier = f.sequence(ASN1ObjectIdentifier("1.2.3.5"), org.bouncycastle.asn1.DERUTF8String("prueba"))
        val policies = f.sequence(f.sequence(policyId), f.sequence(policyId.branch("1"), f.sequence(qualifier)))
        val random = Random(0x43455254)
        repeat(5) {
            val references = List(random.nextInt(1, 8)) { f.certId(hash = random.nextBytes(20)) }
            val value = f.sequence(f.sequence(signer, *references.toTypedArray()), policies)
            val old = f.attribute(PKCSObjectIdentifiers.id_aa_signingCertificate, value)
            OfflineCmsAssertions.assertVerified(f.signed(old, f.binding()))
        }
    }

    @Test fun signedPdfChecksTimeForEachRevisionWithoutReclassifyingEarlierSigners() {
        val first = signedPdf(ASN1UTCTime("261208120000Z"))
        val second = signedPdf(ASN1GeneralizedTime("20261208120000Z"), first)
        val report = OfflinePadesVerifier.verify(second)
        assertEquals(OfflineCmsStatus.UNSUPPORTED, report.status)
        assertEquals(1, report.verifiedSigners)
        assertEquals(listOf(true, false), report.document!!.signatures.map { it.verified })
    }

    @Test fun cmsTimeEncodingBoundaryIsIndependentOfLocalDateOrPdfDictionaryClock() {
        val random = Random(0x50444631)
        repeat(5) {
            val monthDay = "02" + random.nextInt(1, 28).toString().padStart(2, '0') + "120000Z"
            val year = random.nextInt(2000, 2050)
            assertEquals(OfflineCmsStatus.VERIFIED,
                OfflinePadesVerifier.verify(signedPdf(ASN1UTCTime((year % 100).toString().padStart(2, '0') + monthDay))).status)
            assertEquals(OfflineCmsStatus.UNSUPPORTED,
                OfflinePadesVerifier.verify(signedPdf(ASN1GeneralizedTime(year.toString() + monthDay))).status)
            assertEquals(OfflineCmsStatus.VERIFIED,
                OfflinePadesVerifier.verify(signedPdf(ASN1GeneralizedTime((year + 50).toString() + monthDay))).status)
        }
    }

    private fun signedPdf(time: ASN1Encodable, previous: ByteArray? = null): ByteArray =
        OfflinePadesVerifierTest.signedPdf(previous, assertions = PadesCmsFixtureAssertions(time, withLegacyBinding = true))
}
