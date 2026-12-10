package dev.junta.firmamobile.verification

import java.security.MessageDigest
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsParsingPropertyTest {
    @Test
    fun seededEncapsulatedAndDetachedContainersPreservePayloadAndCounts() {
        val random = Random(13030)
        val signers = List(3) { OfflineCmsFixtures.signer() }
        repeat(24) {
            val count = random.nextInt(1, 4)
            val chosen = signers.take(count)
            val payload = random.nextBytes(random.nextInt(1, 512))
            val encapsulate = random.nextBoolean()
            val cms = OfflineCmsFixtures.signed(
                content = payload,
                signers = chosen,
                options = OfflineCmsOptions(encapsulate = encapsulate),
            )
            val parsed = OfflineCmsParsing.parse(cms)
            assertEquals(count, parsed.signerCount)
            assertEquals(count, parsed.certificates.size)
            if (encapsulate) {
                assertArrayEquals(payload, parsed.attachedContent)
            } else {
                assertNull(parsed.attachedContent)
            }
        }
    }

    @Test
    fun enforcesSignerCertificateSizeCrlAndContentTypeBoundaries() {
        val signer = OfflineCmsFixtures.signer()
        val payload = "cms-limit-check".toByteArray(Charsets.UTF_8)

        assertThrows(OfflineCmsLimitException::class.java) {
            OfflineCmsParsing.parse(ByteArray(OFFLINE_CMS_MAX_BYTES + 1))
        }
        val nineSigners = List(9) { OfflineCmsFixtures.signer() }
        assertThrows(OfflineCmsLimitException::class.java) {
            OfflineCmsParsing.parse(OfflineCmsFixtures.signed(payload, nineSigners))
        }
        val thirtyThreeCerts = List(33) { OfflineCmsFixtures.signer().certificate }
        assertThrows(OfflineCmsLimitException::class.java) {
            OfflineCmsParsing.parse(
                OfflineCmsFixtures.signed(payload, listOf(signer), OfflineCmsOptions(certificates = thirtyThreeCerts)),
            )
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsParsing.parse(
                OfflineCmsFixtures.signed(
                    payload,
                    listOf(signer),
                    OfflineCmsOptions(crls = listOf(OfflineCmsFixtures.crl(signer))),
                ),
            )
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsParsing.parse(
                OfflineCmsFixtures.signed(
                    payload,
                    listOf(signer),
                    OfflineCmsOptions(contentType = CMSObjectIdentifiers.envelopedData),
                ),
            )
        }
        val nonSignedDataRoot = ContentInfo(CMSObjectIdentifiers.data, DEROctetString(payload))
            .getEncoded(ASN1Encoding.DER)
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsParsing.parse(nonSignedDataRoot)
        }
        val zeroSigners = rewriteSignedData(OfflineCmsFixtures.signed(payload, listOf(signer))) { data ->
            SignedData(
                data.version,
                data.digestAlgorithms,
                data.encapContentInfo,
                data.certificates,
                data.crLs,
                DERSet(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsParsing.parse(zeroSigners)
        }
    }

    @Test
    fun seededTrailingAndTruncatedMutationsFailCanonicalRootValidation() {
        val random = Random(13030)
        val signer = OfflineCmsFixtures.signer()
        val valid = OfflineCmsFixtures.signed("canonical-root".toByteArray(Charsets.UTF_8), listOf(signer))
        repeat(64) {
            val extra = random.nextBytes(random.nextInt(1, 16))
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsParsing.parse(valid + extra)
            }
            val cut = random.nextInt(1, valid.size)
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsParsing.parse(valid.copyOf(cut))
            }
        }
    }

    @Test
    fun validatesSignedDataAndSignerVersionsForIssuerSerialAndSubjectKeyId() {
        val signer = OfflineCmsFixtures.signer()
        val payload = "version-check".toByteArray(Charsets.UTF_8)
        val issuerSerialCms = OfflineCmsFixtures.signed(payload, listOf(signer))
        assertEquals(1, OfflineCmsParsing.parse(issuerSerialCms).signerCount)

        for (badVersion in listOf(0L, 2L, 3L, 4L)) {
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsParsing.parse(OfflineCmsVersionFixtures.withSignedDataVersion(issuerSerialCms, badVersion))
            }
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsParsing.parse(OfflineCmsVersionFixtures.withSignerVersion(issuerSerialCms, badVersion))
            }
        }

        val keyId = MessageDigest.getInstance("SHA-1").digest(signer.certificate.publicKey.encoded)
        val skiSignerCms = OfflineCmsSignerInfoFixtures.changeSigner(issuerSerialCms, 0) { original ->
            SignerInfo(
                SignerIdentifier(DEROctetString(keyId)),
                original.digestAlgorithm,
                original.authenticatedAttributes,
                original.digestEncryptionAlgorithm,
                original.encryptedDigest,
                original.unauthenticatedAttributes,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsParsing.parse(skiSignerCms)
        }
        val validSkiCms = OfflineCmsVersionFixtures.withSignedDataVersion(skiSignerCms, 3L)
        assertEquals(1, OfflineCmsParsing.parse(validSkiCms).signerCount)
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsParsing.parse(OfflineCmsVersionFixtures.withSignerVersion(validSkiCms, 1L))
        }
    }

    @Test
    fun allowsAbsentCertificateSetAndRejectsNonSequenceCertificateChoices() {
        val signer = OfflineCmsFixtures.signer()
        val payload = "cert-choices".toByteArray(Charsets.UTF_8)
        val noCerts = OfflineCmsFixtures.signed(
            payload,
            listOf(signer),
            OfflineCmsOptions(certificates = emptyList()),
        )
        val parsed = OfflineCmsParsing.parse(noCerts)
        assertTrue(parsed.certificates.isEmpty())
        assertEquals(1, parsed.signerCount)

        val attrCertChoice = rewriteSignedData(noCerts) { data ->
            val vector = ASN1EncodableVector()
            vector.add(DERTaggedObject(false, 1, DERSequence(ASN1Integer(1))))
            SignedData(
                data.version,
                data.digestAlgorithms,
                data.encapContentInfo,
                DERSet(vector),
                data.crLs,
                data.signerInfos,
            )
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsParsing.parse(attrCertChoice)
        }
    }

    private fun rewriteSignedData(cms: ByteArray, transform: (SignedData) -> SignedData): ByteArray {
        val contentInfo = ContentInfo.getInstance(ASN1Primitive.fromByteArray(cms))
        val updated = transform(SignedData.getInstance(contentInfo.content))
        return ContentInfo(contentInfo.contentType, updated).getEncoded(ASN1Encoding.DER)
    }
}
