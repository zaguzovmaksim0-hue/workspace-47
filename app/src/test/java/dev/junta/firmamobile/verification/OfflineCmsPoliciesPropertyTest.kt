package dev.junta.firmamobile.verification

import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECParameterSpec
import java.security.spec.ECPublicKeySpec
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1UTCTime
import org.bouncycastle.asn1.BERTags
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsPoliciesPropertyTest {
    @Test
    fun acceptsNamedNistSignersAndRejectsExplicitParametersWithIdenticalNumbers() {
        for ((algorithm, curve) in ecProfiles) {
            val signer = OfflineCmsFixtures.signer(algorithm, "EC", curve)
            OfflineCmsAssertions.assertVerified(OfflineCmsFixtures.signed(CONTENT, listOf(signer)))
            val explicit = explicitlyEncoded(signer)

            OfflineCmsAssertions.assertRejected(
                OfflineCmsStatus.UNSUPPORTED,
                OfflineCmsFixtures.signed(CONTENT, listOf(explicit)),
            )
            // A certificate which did not sign the document doesn't widen or narrow the signer's scope.
            OfflineCmsAssertions.assertVerified(
                OfflineCmsFixtures.signed(CONTENT, listOf(signer),
                    OfflineCmsOptions(certificates = listOf(signer.certificate, explicit.certificate))),
            )
        }
    }

    @Test
    fun subjectKeyIdentifierSelectsTheSameCertificateAndDuplicateIdsStayInvalid() {
        val signer = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256r1")
        val explicit = explicitlyEncoded(signer)
        fun withKeyId(material: OfflineCmsSignerMaterial): ByteArray {
            // BC's selector uses the SPKI fingerprint when the fixture has no subjectKeyIdentifier extension.
            val id = MessageDigest.getInstance("SHA-1").digest(material.certificate.publicKey.encoded)
            val cms = OfflineCmsFixtures.signed(CONTENT, listOf(material))
            val changed = OfflineCmsSignerInfoFixtures.changeSigner(cms, 0) { original ->
                SignerInfo(SignerIdentifier(DEROctetString(id)), original.digestAlgorithm,
                    original.authenticatedAttributes, original.digestEncryptionAlgorithm,
                    original.encryptedDigest, original.unauthenticatedAttributes)
            }
            return OfflineCmsVersionFixtures.withSignedDataVersion(changed, KEY_IDENTIFIER_VERSION)
        }
        OfflineCmsAssertions.assertVerified(withKeyId(signer))
        OfflineCmsAssertions.assertRejected(OfflineCmsStatus.UNSUPPORTED, withKeyId(explicit))
        val sameSerial = signer.certificate.serialNumber.longValueExact()
        val duplicate = OfflineCmsFixtures.certificate(explicit.keyPair, sameSerial)
        val duplicateIds = OfflineCmsOptions(certificates = listOf(signer.certificate, duplicate))
        OfflineCmsAssertions.assertRejected(OfflineCmsStatus.INVALID,
            OfflineCmsFixtures.signed(CONTENT, listOf(signer), duplicateIds))
    }

    @Test
    fun enforcesDefiniteMinimalTagsLengthsAndASingleBoundedRoot() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val tag = random.nextInt(1, FIRST_HIGH_TAG)
            val payload = random.nextBytes(random.nextInt(0, SAMPLE_LENGTH))
            val encoded = DERTaggedObject(false, tag, DEROctetString(payload)).encoded
            assertTrue(OfflineCmsDer.hasSafeNesting(encoded))
            // A tag below 31 has exactly one identifier octet in DER.
            val nonminimal = byteArrayOf(CONTEXT_HIGH_TAG, tag.toByte()) + encoded.drop(1).toByteArray()
            assertFalse(OfflineCmsDer.hasSafeNesting(nonminimal))
            assertFalse(OfflineCmsDer.hasSafeNesting(encoded.copyOf(encoded.size - 1)))
            assertFalse(OfflineCmsDer.hasSafeNesting(encoded + encoded))
            val high = random.nextInt(FIRST_HIGH_TAG, Int.MAX_VALUE)
            assertTrue(OfflineCmsDer.hasSafeNesting(DERTaggedObject(false, high, DEROctetString(payload)).encoded))
        }
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0, 0))) // EOC is never a DER value.
        val tag = BERTags.OCTET_STRING.toByte()
        val nonminimalLength = byteArrayOf(tag, 0x81.toByte(), 1, 0)
        val unrepresentableLength = byteArrayOf(tag, 0x84.toByte()) + ByteArray(4) { 0xff.toByte() }
        assertFalse(OfflineCmsDer.hasSafeNesting(nonminimalLength))
        assertFalse(OfflineCmsDer.hasSafeNesting(unrepresentableLength))
        assertThrows(OfflineCmsLimitException::class.java) {
            OfflineCmsParsing.parse(ByteArray(OFFLINE_CMS_MAX_BYTES + 1))
        }
    }

    @Test
    fun calendarValidityPrecedesChoiceOfUtcOrGeneralizedRepresentation() {
        val random = Random(SEED)
        val formatter = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT)
        repeat(SAMPLES) {
            val date = LocalDate.ofEpochDay(random.nextLong(FIRST_DAY, LAST_DAY))
            val text = date.format(formatter) + "120000Z"
            if (date.year in UTC_YEARS) {
                OfflineCmsSigningTimePolicy.validate(ASN1UTCTime(text.substring(2)))
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsSigningTimePolicy.validate(ASN1GeneralizedTime(text))
                }
            } else {
                OfflineCmsSigningTimePolicy.validate(ASN1GeneralizedTime(text))
            }
        }
        // Impossible dates are invalid, not merely an unsupported representation of a valid date.
        val bad = "20240230000000Z".toByteArray(Charsets.US_ASCII)
        val typed = ASN1Primitive.fromByteArray(byteArrayOf(BERTags.GENERALIZED_TIME.toByte(), bad.size.toByte()) + bad)
        assertThrows(IllegalArgumentException::class.java) { OfflineCmsSigningTimePolicy.validate(typed) }
    }

    @Test
    fun essCertificateHashBindsExactLengthAndOctets() {
        val fixture = OfflineCadesFixtures()
        val random = Random(SEED)
        fun validate(hash: ByteArray) {
            val id = fixture.certId(hash = hash)
            OfflineCmsSigningCertificatePolicy.validate(
                fixture.sequence(fixture.sequence(id)), fixture.certificate, emptySet(),
            )
        }
        val expected = fixture.certificateHash()
        validate(expected)
        repeat(SAMPLES) {
            val changed = expected.copyOf()
            val index = random.nextInt(changed.size)
            changed[index] = (changed[index].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
            assertThrows(IllegalArgumentException::class.java) { validate(changed) }
            val short = expected.copyOf(random.nextInt(expected.size))
            assertThrows(IllegalArgumentException::class.java) { validate(short) }
        }
    }

    private fun explicitlyEncoded(signer: OfflineCmsSignerMaterial): OfflineCmsSignerMaterial {
        val pub = signer.keyPair.public as ECPublicKey
        val numbers = pub.params.run { ECParameterSpec(curve, generator, order, cofactor) }
        val explicit = KeyFactory.getInstance("EC", OfflineCmsFixtures.provider)
            .generatePublic(ECPublicKeySpec(pub.w, numbers))
        assertTrue(SubjectPublicKeyInfo.getInstance(explicit.encoded).algorithm.parameters is ASN1Sequence)
        val pair = KeyPair(explicit, signer.keyPair.private)
        val serial = signer.certificate.serialNumber.longValueExact() + SERIAL_OFFSET
        val cert = OfflineCmsFixtures.certificate(pair, serial)
        return signer.copy(keyPair = pair, certificate = cert)
    }

    private companion object {
        const val SEED = 0x43534D37
        const val SAMPLES = 64
        const val FIRST_HIGH_TAG = 31
        const val SAMPLE_LENGTH = 260
        const val CONTEXT_HIGH_TAG = 0x9f.toByte()
        const val FIRST_DAY = -20_000L
        const val LAST_DAY = 50_000L
        const val SERIAL_OFFSET = 20_000L
        const val KEY_IDENTIFIER_VERSION = 3L
        val UTC_YEARS = 1950..2049
        val CONTENT = "Solicitud de prueba".toByteArray(Charsets.UTF_8)
        val ecProfiles = listOf(
            "SHA256withECDSA" to "secp256r1",
            "SHA384withECDSA" to "secp384r1",
            "SHA512withECDSA" to "secp521r1",
        )
    }
}
