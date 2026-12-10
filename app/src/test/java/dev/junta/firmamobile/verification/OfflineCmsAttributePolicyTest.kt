package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1GeneralizedTime
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1UTCTime
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAlgorithmProtection
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsAttributePolicyTest {
    private val fixture = OfflineCadesFixtures()
    private val baseCms = OfflineCmsFixtures.signed(fixture.content, listOf(fixture.material))

    @Test
    fun allowsDirectSignatureWithoutSignedAttributesAndRejectsEmptyOrUnsigned() {
        val directCms = OfflineCmsFixtures.signed(
            fixture.content,
            listOf(fixture.material),
            OfflineCmsOptions(directSignature = true),
        )
        assertTrue(OfflineCmsAttributePolicy.validate(signerInfoFrom(directCms), fixture.certificate, setOf(SHA384.id)))

        val emptySignedSet = withSignedAttributes(baseCms, emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsAttributePolicy.validate(emptySignedSet, fixture.certificate, setOf(SHA384.id))
        }

        val nonEmptyUnsigned = OfflineCmsAttributeFixtures.appendUnsignedAttribute(
            baseCms,
            Attribute(ASN1ObjectIdentifier(UNKNOWN_OID), DERSet(DEROctetString(byteArrayOf(1)))),
        )
        val emptyUnsigned = OfflineCmsSignerInfoFixtures.changeSigner(baseCms, 0) { signer ->
            SignerInfo(
                signer.sid,
                signer.digestAlgorithm,
                signer.authenticatedAttributes,
                signer.digestEncryptionAlgorithm,
                signer.encryptedDigest,
                DERSet(),
            )
        }
        listOf(nonEmptyUnsigned, emptyUnsigned).forEach { cms ->
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAttributePolicy.validate(signerInfoFrom(cms), fixture.certificate, setOf(SHA384.id))
            }
        }
    }

    @Test
    fun enforcesMandatoryUniqueSingleValueWellFormedSignedAttributes() {
        assertTrue(OfflineCmsAttributePolicy.validate(signerInfoFrom(baseCms), fixture.certificate, setOf(SHA384.id)))
        val ctOid = CMSAttributes.contentType
        val mdOid = CMSAttributes.messageDigest
        val unknownOid = ASN1ObjectIdentifier(UNKNOWN_OID)
        val replacedInvalid = listOf(
            ctOid to fixture.attribute(ctOid, CMSObjectIdentifiers.data, CMSObjectIdentifiers.data),
            mdOid to fixture.attribute(mdOid, DEROctetString(byteArrayOf(1)), DEROctetString(byteArrayOf(2))),
            ctOid to fixture.attribute(ctOid, ASN1Integer(1L)),
            mdOid to fixture.attribute(mdOid, ASN1Integer(1L)),
        ).map { (oid, attr) ->
            signerInfoFrom(OfflineCmsAttributeFixtures.replaceSignedAttribute(baseCms, oid, attr))
        }
        val invalidSigners = listOf(ctOid, mdOid).flatMap { oid ->
            listOf(
                signerInfoFrom(OfflineCmsAttributeFixtures.removeSignedAttribute(baseCms, oid)),
                signerInfoFrom(OfflineCmsAttributeFixtures.duplicateSignedAttribute(baseCms, oid)),
                signerInfoFrom(
                    OfflineCmsAttributeFixtures.replaceSignedAttribute(baseCms, oid, Attribute(oid, DERSet())),
                ),
            )
        } + replacedInvalid + listOf(
            withSignedAttributes(baseCms, baseAttributes() + fixture.sequence(unknownOid, DERSet(), ASN1Integer(1L))),
            withSignedAttributes(baseCms, baseAttributes() + fixture.sequence(unknownOid)),
        )
        invalidSigners.forEach { signer ->
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id))
            }
        }

        val unsupportedCms = listOf(
            OfflineCmsAttributeFixtures.replaceSignedAttribute(baseCms, ctOid, fixture.attribute(ctOid, unknownOid)),
            OfflineCmsAttributeFixtures.appendSignedAttribute(
                baseCms,
                fixture.attribute(unknownOid, DEROctetString(byteArrayOf(1))),
            ),
        )
        unsupportedCms.forEach { cms ->
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAttributePolicy.validate(signerInfoFrom(cms), fixture.certificate, setOf(SHA384.id))
            }
        }
    }

    @Test
    fun validatesSigningTimeAndAlgorithmProtectionAttributes() {
        val validUtc = fixture.attribute(CMSAttributes.signingTime, ASN1UTCTime("261210120000Z"))
        val validGeneralized = fixture.attribute(CMSAttributes.signingTime, ASN1GeneralizedTime("20500101000000Z"))
        listOf(validUtc, validGeneralized).forEach { attr ->
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, attr))
            assertTrue(OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id)))
        }

        val utcRangeGeneralized = fixture.attribute(
            CMSAttributes.signingTime,
            ASN1GeneralizedTime("20261210120000Z"),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, utcRangeGeneralized))
            OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id))
        }
        val badTimeType = fixture.attribute(CMSAttributes.signingTime, ASN1Integer(1L))
        assertThrows(IllegalArgumentException::class.java) {
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, badTimeType))
            OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id))
        }

        val baseSigner = signerInfoFrom(baseCms)
        val digestAlg = AlgorithmIdentifier(ASN1ObjectIdentifier(baseSigner.digestAlgOID))
        val sigAlg = AlgorithmIdentifier(ASN1ObjectIdentifier(baseSigner.encryptionAlgOID))
        val validProtect = fixture.attribute(
            CMSAttributes.cmsAlgorithmProtect,
            CMSAlgorithmProtection(digestAlg, CMSAlgorithmProtection.SIGNATURE, sigAlg),
        )
        assertTrue(
            OfflineCmsAttributePolicy.validate(
                signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, validProtect)),
                fixture.certificate,
                setOf(SHA384.id),
            ),
        )

        val badProtects = listOf(
            CMSAlgorithmProtection(AlgorithmIdentifier(SHA256), CMSAlgorithmProtection.SIGNATURE, sigAlg),
            CMSAlgorithmProtection(digestAlg, CMSAlgorithmProtection.SIGNATURE, AlgorithmIdentifier(SHA256)),
            CMSAlgorithmProtection(digestAlg, CMSAlgorithmProtection.MAC, AlgorithmIdentifier(SHA256)),
        )
        badProtects.forEach { protection ->
            val attr = fixture.attribute(CMSAttributes.cmsAlgorithmProtect, protection)
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, attr))
                OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id))
            }
        }
    }

    @Test
    fun validatesLegacyAndV2SigningCertificateAttributes() {
        val sha1Hash = fixture.certificateHash("SHA-1")
        val legacyValid = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_signingCertificate,
            fixture.sequence(fixture.sequence(fixture.sequence(DEROctetString(sha1Hash)))),
        )
        assertTrue(
            OfflineCmsAttributePolicy.validate(
                signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, legacyValid)),
                fixture.certificate,
                emptySet(),
            ),
        )

        val badSha1 = sha1Hash.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        val legacyBadHash = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_signingCertificate,
            fixture.sequence(fixture.sequence(fixture.sequence(DEROctetString(badSha1)))),
        )
        assertThrows(IllegalArgumentException::class.java) {
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, legacyBadHash))
            OfflineCmsAttributePolicy.validate(signer, fixture.certificate, emptySet())
        }

        val legacyNonSeq = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_signingCertificate,
            DEROctetString(byteArrayOf(1)),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, legacyNonSeq))
            OfflineCmsAttributePolicy.validate(signer, fixture.certificate, emptySet())
        }

        val v2Default = fixture.binding()
        assertTrue(
            OfflineCmsAttributePolicy.validate(
                signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, v2Default)),
                fixture.certificate,
                emptySet(),
            ),
        )

        val v2Sha384 = fixture.binding(
            fixture.certId(
                algorithm = AlgorithmIdentifier(SHA384),
                hash = fixture.certificateHash("SHA-384"),
            ),
        )
        val v2Sha384Signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, v2Sha384))
        assertTrue(OfflineCmsAttributePolicy.validate(v2Sha384Signer, fixture.certificate, setOf(SHA384.id)))
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAttributePolicy.validate(v2Sha384Signer, fixture.certificate, emptySet())
        }
    }

    @Test
    fun classifiesSignaturePolicySupportedUnsupportedAndMalformed() {
        val implied = fixture.attribute(PKCSObjectIdentifiers.id_aa_ets_sigPolicyId, DERNull.INSTANCE)
        val supported = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_ets_sigPolicyId,
            policyValue(SHA256, URI_QUALIFIER_OID),
        )
        listOf(implied, supported).forEach { attr ->
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, attr))
            assertTrue(OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id)))
        }

        val unsupportedDigest = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_ets_sigPolicyId,
            policyValue(ASN1ObjectIdentifier(UNKNOWN_OID), null),
        )
        val unsupportedQualifier = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_ets_sigPolicyId,
            policyValue(SHA256, ASN1ObjectIdentifier(UNKNOWN_OID)),
        )
        listOf(unsupportedDigest, unsupportedQualifier).forEach { attr ->
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, attr))
            assertFalse(OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id)))
        }

        val malformed = fixture.attribute(PKCSObjectIdentifiers.id_aa_ets_sigPolicyId, ASN1Integer(1L))
        assertThrows(IllegalArgumentException::class.java) {
            val signer = signerInfoFrom(OfflineCmsAttributeFixtures.appendSignedAttribute(baseCms, malformed))
            OfflineCmsAttributePolicy.validate(signer, fixture.certificate, setOf(SHA384.id))
        }

        val unsupportedWithForbidden = withSignedAttributes(
            baseCms,
            baseAttributes() + listOf(
                unsupportedDigest,
                fixture.attribute(ASN1ObjectIdentifier(UNKNOWN_OID), DEROctetString(byteArrayOf(1))),
            ),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAttributePolicy.validate(unsupportedWithForbidden, fixture.certificate, setOf(SHA384.id))
        }

        val unsupportedWithoutDigest = withSignedAttributes(
            baseCms,
            listOf(
                fixture.attribute(CMSAttributes.contentType, CMSObjectIdentifiers.data),
                unsupportedDigest,
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsAttributePolicy.validate(unsupportedWithoutDigest, fixture.certificate, setOf(SHA384.id))
        }
    }

    @Test
    fun seededRandomSignedAttributeSubsetsAndMutationsPreservePolicy() {
        val random = Random(SEED)
        val baseSigner = signerInfoFrom(baseCms)
        val protect = fixture.attribute(
            CMSAttributes.cmsAlgorithmProtect,
            CMSAlgorithmProtection(
                AlgorithmIdentifier(ASN1ObjectIdentifier(baseSigner.digestAlgOID)),
                CMSAlgorithmProtection.SIGNATURE,
                AlgorithmIdentifier(ASN1ObjectIdentifier(baseSigner.encryptionAlgOID)),
            ),
        )
        val signingTime = fixture.attribute(CMSAttributes.signingTime, ASN1UTCTime("261210120000Z"))
        val legacyCert = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_signingCertificate,
            fixture.sequence(fixture.sequence(fixture.sequence(DEROctetString(fixture.certificateHash("SHA-1"))))),
        )
        val v2Cert = fixture.binding()
        val supportedPolicy = fixture.attribute(PKCSObjectIdentifiers.id_aa_ets_sigPolicyId, DERNull.INSTANCE)
        val unsupportedPolicy = fixture.attribute(
            PKCSObjectIdentifiers.id_aa_ets_sigPolicyId,
            policyValue(ASN1ObjectIdentifier(UNKNOWN_OID), null),
        )
        val optionalValid = listOf(signingTime, legacyCert, v2Cert, protect)

        repeat(SAMPLES) {
            val chosen = mutableListOf<ASN1Encodable>().apply { addAll(baseAttributes()) }
            optionalValid.forEach { if (random.nextBoolean()) chosen.add(it) }
            val policyMode = random.nextInt(POLICY_MODES)
            val expectSupported = policyMode != UNSUPPORTED_POLICY_MODE
            if (policyMode == SUPPORTED_POLICY_MODE) chosen.add(supportedPolicy)
            if (policyMode == UNSUPPORTED_POLICY_MODE) chosen.add(unsupportedPolicy)

            chosen.shuffle(random)
            val validSigner = withSignedAttributes(baseCms, chosen)
            assertEquals(
                expectSupported,
                OfflineCmsAttributePolicy.validate(validSigner, fixture.certificate, setOf(SHA384.id)),
            )

            val unknownOid = ASN1ObjectIdentifier("$SYNTHETIC_OID_PREFIX.${random.nextInt(1, RANDOM_OID_BOUND)}")
            val withUnknown = withSignedAttributes(
                baseCms,
                chosen + fixture.attribute(unknownOid, DEROctetString(byteArrayOf(1))),
            )
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAttributePolicy.validate(withUnknown, fixture.certificate, setOf(SHA384.id))
            }

            val duplicateTarget = chosen[random.nextInt(chosen.size)]
            val withDuplicate = withSignedAttributes(baseCms, chosen + duplicateTarget)
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsAttributePolicy.validate(withDuplicate, fixture.certificate, setOf(SHA384.id))
            }
        }
    }

    private fun baseAttributes(): List<ASN1Encodable> {
        val attributes = OfflineCmsSignerInfoFixtures.signerInfos(baseCms).single().authenticatedAttributes
        return (0 until attributes.size()).map { attributes.getObjectAt(it) }
    }

    private fun signerInfoFrom(cms: ByteArray): SignerInformation =
        CMSSignedData(cms).signerInfos.signers.single()

    private fun withSignedAttributes(
        cms: ByteArray,
        attributes: List<ASN1Encodable>,
    ): SignerInformation {
        val vector = ASN1EncodableVector().apply { attributes.forEach { add(it) } }
        val altered = OfflineCmsSignerInfoFixtures.changeSigner(cms, 0) { signer ->
            SignerInfo(
                signer.sid,
                signer.digestAlgorithm,
                DERSet(vector),
                signer.digestEncryptionAlgorithm,
                signer.encryptedDigest,
                signer.unauthenticatedAttributes,
            )
        }
        return signerInfoFrom(altered)
    }

    private fun policyValue(
        digest: ASN1ObjectIdentifier,
        qualifierOid: ASN1ObjectIdentifier?,
    ): DERSequence {
        val hash = fixture.sequence(fixture.sequence(digest), DEROctetString(ByteArray(SHA256_BYTES)))
        return if (qualifierOid == null) {
            fixture.sequence(ASN1ObjectIdentifier(POLICY_OID), hash)
        } else {
            val qualifierValue: ASN1Encodable = if (qualifierOid == URI_QUALIFIER_OID) {
                DERIA5String("https://example.invalid/policy")
            } else {
                DERNull.INSTANCE
            }
            fixture.sequence(
                ASN1ObjectIdentifier(POLICY_OID),
                hash,
                fixture.sequence(fixture.sequence(qualifierOid, qualifierValue)),
            )
        }
    }

    private companion object {
        const val SEED = 13021
        const val SAMPLES = 48
        const val SHA256_BYTES = 32
        const val POLICY_MODES = 3
        const val SUPPORTED_POLICY_MODE = 1
        const val UNSUPPORTED_POLICY_MODE = 2
        const val RANDOM_OID_BOUND = 10_000
        const val SYNTHETIC_OID_PREFIX = "1.3.6.1.4.1.99999"
        const val POLICY_OID = "1.2.3.4"
        const val UNKNOWN_OID = "1.2.3.4.5"

        val SHA256: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha256
        val SHA384: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha384
        val URI_QUALIFIER_OID = ASN1ObjectIdentifier("1.2.840.113549.1.9.16.5.1")
    }
}
