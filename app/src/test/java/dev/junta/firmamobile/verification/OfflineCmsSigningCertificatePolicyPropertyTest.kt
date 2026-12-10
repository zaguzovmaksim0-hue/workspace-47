package dev.junta.firmamobile.verification

import java.math.BigInteger
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.GeneralName
import org.junit.Assert.assertThrows
import org.junit.Test

class OfflineCmsSigningCertificatePolicyPropertyTest {
    @Test
    fun enforcesCardinalityOfSigningCertificateAndCertIdSequences() {
        val fixture = OfflineCadesFixtures()
        val validCertId = fixture.certId()
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validate(DEROctetString(byteArrayOf(1)), fixture.certificate, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validate(DERSequence(), fixture.certificate, emptySet())
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            val twoBindings = fixture.sequence(fixture.sequence(validCertId), fixture.sequence())
            OfflineCmsSigningCertificatePolicy.validate(twoBindings, fixture.certificate, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            val emptyCertIds = fixture.sequence(DERSequence())
            OfflineCmsSigningCertificatePolicy.validate(emptyCertIds, fixture.certificate, emptySet())
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            val twoCertIds = fixture.sequence(fixture.sequence(validCertId, validCertId))
            OfflineCmsSigningCertificatePolicy.validate(twoCertIds, fixture.certificate, emptySet())
        }
    }

    @Test
    fun validatesDefaultAndExplicitDigestIdentifiersAgainstDeclaredSet() {
        val fixture = OfflineCadesFixtures()
        val sha256Oid = NISTObjectIdentifiers.id_sha256
        val sha384Oid = NISTObjectIdentifiers.id_sha384
        val sha512Oid = NISTObjectIdentifiers.id_sha512

        val implicitSha256 = fixture.sequence(fixture.sequence(fixture.certId()))
        OfflineCmsSigningCertificatePolicy.validate(implicitSha256, fixture.certificate, emptySet())

        val explicitSha256 = fixture.sequence(
            fixture.sequence(fixture.certId(algorithm = AlgorithmIdentifier(sha256Oid, DERNull.INSTANCE))),
        )
        OfflineCmsSigningCertificatePolicy.validate(explicitSha256, fixture.certificate, emptySet())

        for ((oid, name) in listOf(sha384Oid to "SHA-384", sha512Oid to "SHA-512")) {
            val certId = fixture.certId(
                algorithm = AlgorithmIdentifier(oid),
                hash = fixture.certificateHash(name),
            )
            val binding = fixture.sequence(fixture.sequence(certId))
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsSigningCertificatePolicy.validate(binding, fixture.certificate, emptySet())
            }
            OfflineCmsSigningCertificatePolicy.validate(binding, fixture.certificate, setOf(oid.id))
        }

        val sha1CertId = fixture.certId(
            algorithm = AlgorithmIdentifier(ASN1ObjectIdentifier("1.3.14.3.2.26")),
            hash = fixture.certificateHash("SHA-1"),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsSigningCertificatePolicy.validate(
                fixture.sequence(fixture.sequence(sha1CertId)),
                fixture.certificate,
                setOf("1.3.14.3.2.26"),
            )
        }
        val badAlg = fixture.certId(algorithm = fixture.sequence(ASN1Integer(1)))
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validate(
                fixture.sequence(fixture.sequence(badAlg)),
                fixture.certificate,
                emptySet(),
            )
        }
    }

    @Test
    fun seededHashMutationsFailAcrossAllSupportedAndLegacyDigests() {
        val random = Random(13030)
        val fixture = OfflineCadesFixtures()
        val digests = listOf(
            NISTObjectIdentifiers.id_sha256 to "SHA-256",
            NISTObjectIdentifiers.id_sha384 to "SHA-384",
            NISTObjectIdentifiers.id_sha512 to "SHA-512",
        )
        repeat(90) {
            val (oid, name) = digests[random.nextInt(digests.size)]
            val expected = fixture.certificateHash(name)
            val alg = AlgorithmIdentifier(oid)
            val certId = fixture.certId(
                algorithm = alg,
                hash = expected,
                issuerSerial = fixture.issuerSerial(),
            )
            val valid = fixture.sequence(fixture.sequence(certId))
            OfflineCmsSigningCertificatePolicy.validate(valid, fixture.certificate, setOf(oid.id))

            val flipped = expected.copyOf()
            val pos = random.nextInt(flipped.size)
            flipped[pos] = (flipped[pos].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
            val invalid = fixture.sequence(fixture.sequence(fixture.certId(algorithm = alg, hash = flipped)))
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsSigningCertificatePolicy.validate(invalid, fixture.certificate, setOf(oid.id))
            }
        }
        val sha1 = fixture.certificateHash("SHA-1")
        OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, null, fixture.certificate)
        OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, fixture.issuerSerial(), fixture.certificate)
        repeat(60) {
            val mutated = sha1.copyOf()
            val idx = random.nextInt(mutated.size)
            mutated[idx] = (mutated[idx].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(mutated, null, fixture.certificate)
            }
        }
    }

    @Test
    fun enforcesIssuerSerialStructureTaggingAndExactMatch() {
        val fixture = OfflineCadesFixtures()
        val sha1 = fixture.certificateHash("SHA-1")
        val validIssuer = fixture.certificate.issuer
        val validSerial = fixture.certificate.serialNumber

        val extraField = fixture.sequence(
            fixture.sequence(DERTaggedObject(true, GeneralName.directoryName, validIssuer)),
            ASN1Integer(validSerial),
            ASN1Integer(1),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, extraField, fixture.certificate)
        }
        val shortField = fixture.sequence(
            fixture.sequence(DERTaggedObject(true, GeneralName.directoryName, validIssuer)),
        )
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, shortField, fixture.certificate)
        }
        val twoNames = fixture.sequence(
            fixture.sequence(
                DERTaggedObject(true, GeneralName.directoryName, validIssuer),
                DERTaggedObject(true, GeneralName.directoryName, validIssuer),
            ),
            ASN1Integer(validSerial),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, twoNames, fixture.certificate)
        }
        val wrongTag = fixture.sequence(
            fixture.sequence(DERTaggedObject(true, GeneralName.dNSName, validIssuer)),
            ASN1Integer(validSerial),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, wrongTag, fixture.certificate)
        }
        val implicitTag = fixture.sequence(
            fixture.sequence(DERTaggedObject(false, GeneralName.directoryName, validIssuer.toASN1Primitive())),
            ASN1Integer(validSerial),
        )
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, implicitTag, fixture.certificate)
        }
        val wrongIssuer = fixture.issuerSerial(issuer = X500Name("CN=Different Issuer"))
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, wrongIssuer, fixture.certificate)
        }
        for (badSerial in listOf(BigInteger.ZERO, BigInteger.valueOf(-1), validSerial.add(BigInteger.ONE))) {
            val mismatch = fixture.issuerSerial(serial = badSerial)
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsSigningCertificatePolicy.validateLegacyLeaf(sha1, mismatch, fixture.certificate)
            }
        }
    }
}
