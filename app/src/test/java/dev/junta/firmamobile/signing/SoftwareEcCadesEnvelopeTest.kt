package dev.junta.firmamobile.signing

import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.IssuerAndSerialNumber
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SoftwareEcCadesEnvelopeTest {
    @Test
    fun createAndReadSignerRoundTripsAllNamedCurves() {
        val payload = "aemet-envelope-roundtrip".toByteArray()
        val fakeSig = byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x02)
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            val keys = SoftwareEcTestFixtures.keys(algorithm.namedCurve)
            val x509 = SoftwareEcTestFixtures.certificate(keys)
            val policy = SoftwareEcCadesPolicy(algorithm)
            SoftwareEcCadesBuffers().use { buffers ->
                val cert = policy.certificate(x509, algorithm, SoftwareEcCadesLimits(), buffers)
                val attrs = SoftwareEcCadesEnvelope.attributes(payload, cert, policy, buffers)
                val contentInfo = SoftwareEcCadesEnvelope.create(attrs, fakeSig, cert, policy)
                val cmsDer = contentInfo.getEncoded(ASN1Encoding.DER)

                assertEquals(CMSObjectIdentifiers.signedData, contentInfo.contentType)
                val signedData = SignedData.getInstance(contentInfo.content)
                assertEquals(CMSObjectIdentifiers.data, signedData.encapContentInfo.contentType)
                assertNull(signedData.encapContentInfo.content)
                assertEquals(1, signedData.digestAlgorithms.size())
                assertEquals(
                    policy.digestAlgorithm,
                    AlgorithmIdentifier.getInstance(signedData.digestAlgorithms.getObjectAt(0)),
                )
                assertEquals(1, signedData.certificates.size())
                assertArrayEquals(
                    cert.encoded,
                    signedData.certificates.getObjectAt(0).toASN1Primitive().getEncoded(ASN1Encoding.DER),
                )
                assertNull(signedData.crLs)

                val signer = SoftwareEcCadesEnvelope.readSigner(cmsDer)
                val sid = IssuerAndSerialNumber.getInstance(signer.sid.id)
                assertEquals(cert.holder.issuer, sid.name)
                assertEquals(cert.holder.serialNumber, sid.certificateSerialNumber.value)
                assertEquals(policy.digestAlgorithm, signer.digestAlgorithm)
                assertEquals(policy.signatureAlgorithm, signer.digestEncryptionAlgorithm)
                assertArrayEquals(fakeSig, signer.encryptedDigest.octets)
                assertNull(signer.unauthenticatedAttributes)
                assertArrayEquals(
                    attrs.getEncoded(ASN1Encoding.DER),
                    signer.authenticatedAttributes.getEncoded(ASN1Encoding.DER),
                )
            }
        }
    }

    @Test
    fun attributesContainExactContentTypeMessageDigestAndSigningCertificateV2() {
        val payload = byteArrayOf(0, 1, 2, -1, 127, -128)
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            val keys = SoftwareEcTestFixtures.keys(algorithm.namedCurve)
            val x509 = SoftwareEcTestFixtures.certificate(keys)
            val policy = SoftwareEcCadesPolicy(algorithm)
            SoftwareEcCadesBuffers().use { buffers ->
                val cert = policy.certificate(x509, algorithm, SoftwareEcCadesLimits(), buffers)
                val attrs = SoftwareEcCadesEnvelope.attributes(payload, cert, policy, buffers)
                assertEquals(3, attrs.size())

                val table = AttributeTable(attrs)
                val contentType = table.get(CMSAttributes.contentType)
                assertEquals(
                    CMSObjectIdentifiers.data,
                    ASN1ObjectIdentifier.getInstance(contentType.attrValues.getObjectAt(0)),
                )

                val msgDigest = table.get(CMSAttributes.messageDigest)
                val expectedMsgDigest = MessageDigest.getInstance(policy.digestName).digest(payload)
                assertArrayEquals(
                    expectedMsgDigest,
                    DEROctetString.getInstance(msgDigest.attrValues.getObjectAt(0)).octets,
                )

                val certAttr = table.get(PKCSObjectIdentifiers.id_aa_signingCertificateV2)
                val signingCertV2 = SigningCertificateV2.getInstance(certAttr.attrValues.getObjectAt(0))
                assertEquals(1, signingCertV2.certs.size)
                val essCertId = signingCertV2.certs[0]
                assertEquals(policy.digestAlgorithm, essCertId.hashAlgorithm)
                val expectedCertDigest = MessageDigest.getInstance(policy.digestName).digest(cert.encoded)
                assertArrayEquals(expectedCertDigest, essCertId.certHash)
            }
        }
    }

    @Test
    fun readSignerRejectsNonSignedDataContentType() {
        val nonSignedData = ContentInfo(
            CMSObjectIdentifiers.data,
            DEROctetString(byteArrayOf(1, 2, 3, 4)),
        ).getEncoded(ASN1Encoding.DER)
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(nonSignedData)
        }
    }

    @Test
    fun readSignerRejectsZeroAndMultipleSignerInfos() {
        val fixture = SoftwareEcCadesTestFixtures()
        val sd = fixture.signedData
        val zeroSigners = fixture.replaceData(
            SignedData(sd.digestAlgorithms, sd.encapContentInfo, sd.certificates, null, DERSet()),
        )
        val twoSigners = fixture.replaceData(
            SignedData(
                sd.digestAlgorithms,
                sd.encapContentInfo,
                sd.certificates,
                null,
                DERSet(arrayOf(fixture.signer, fixture.signer)),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(zeroSigners)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(twoSigners)
        }
    }

    @Test
    fun readSignerRejectsMalformedTruncatedTrailingAndOverdeepDer() {
        val fixture = SoftwareEcCadesTestFixtures()
        val validDer = fixture.encoded
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(ByteArray(0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(validDer.copyOf(validDer.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(validDer + byteArrayOf(0x00))
        }
        var nested: ASN1Encodable = DEROctetString(byteArrayOf(0x01))
        repeat(26) { nested = DERSequence(nested) }
        val overdeep = nested.toASN1Primitive().getEncoded(ASN1Encoding.DER)
        assertThrows(IllegalArgumentException::class.java) {
            SoftwareEcCadesEnvelope.readSigner(overdeep)
        }
    }

    @Test
    fun propertyEnvelopeRoundTripAndDigestBindingSeeded13025() {
        val rng = Random(13025)
        val curves = SoftwareEcSignatureAlgorithm.entries.map { algorithm ->
            val keys = SoftwareEcTestFixtures.keys(algorithm.namedCurve)
            algorithm to SoftwareEcTestFixtures.certificate(keys)
        }
        repeat(30) { index ->
            val (algorithm, x509) = curves[index % curves.size]
            val policy = SoftwareEcCadesPolicy(algorithm)
            val payload = ByteArray(rng.nextInt(1, 257)).also { rng.nextBytes(it) }
            val sigBytes = ByteArray(rng.nextInt(8, 73)).also { rng.nextBytes(it) }
            SoftwareEcCadesBuffers().use { buffers ->
                val cert = policy.certificate(x509, algorithm, SoftwareEcCadesLimits(), buffers)
                val attrs = SoftwareEcCadesEnvelope.attributes(payload, cert, policy, buffers)
                val der = SoftwareEcCadesEnvelope.create(attrs, sigBytes, cert, policy)
                    .getEncoded(ASN1Encoding.DER)

                val recovered = SoftwareEcCadesEnvelope.readSigner(der)
                assertArrayEquals(sigBytes, recovered.encryptedDigest.octets)

                val table = AttributeTable(recovered.authenticatedAttributes)
                val digestOctets = DEROctetString.getInstance(
                    table.get(CMSAttributes.messageDigest).attrValues.getObjectAt(0),
                ).octets
                assertArrayEquals(MessageDigest.getInstance(policy.digestName).digest(payload), digestOctets)

                val mutated = payload.copyOf()
                val flipPos = rng.nextInt(mutated.size)
                mutated[flipPos] = (mutated[flipPos].toInt() xor 0x01).toByte()
                val mutatedAttrs = SoftwareEcCadesEnvelope.attributes(mutated, cert, policy, buffers)
                val mutatedDigest = DEROctetString.getInstance(
                    AttributeTable(mutatedAttrs).get(CMSAttributes.messageDigest).attrValues.getObjectAt(0),
                ).octets
                assertFalse(digestOctets.contentEquals(mutatedDigest))
            }
        }
    }

    @Test
    fun propertyTruncatedAndExtendedEnvelopesAlwaysRejectedSeeded13025() {
        val rng = Random(13025)
        val validDer = SoftwareEcCadesTestFixtures().encoded
        repeat(32) {
            val cutLen = rng.nextInt(0, validDer.size)
            assertThrows(IllegalArgumentException::class.java) {
                SoftwareEcCadesEnvelope.readSigner(validDer.copyOf(cutLen))
            }
            val suffix = ByteArray(rng.nextInt(1, 9)).also { rng.nextBytes(it) }
            assertThrows(IllegalArgumentException::class.java) {
                SoftwareEcCadesEnvelope.readSigner(validDer + suffix)
            }
            val garbage = ByteArray(rng.nextInt(1, 48)).also { rng.nextBytes(it) }
            try {
                SoftwareEcCadesEnvelope.readSigner(garbage)
                fail("Random garbage DER must not parse as SignerInfo")
            } catch (ex: Exception) {
                assertTrue(
                    "Unexpected exception type: ${ex::class.java.name}",
                    ex is IllegalArgumentException || ex is IOException || ex is ClassCastException,
                )
            }
        }
    }
}
