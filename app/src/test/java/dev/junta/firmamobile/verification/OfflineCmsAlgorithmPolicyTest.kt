package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.IssuerAndSerialNumber
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class OfflineCmsAlgorithmPolicyTest {
    @Test
    fun digestNameMapsOnlyAllowedNistOids() {
        assertEquals("SHA-256", OfflineCmsAlgorithmPolicy.digestName(SHA256.id))
        assertEquals("SHA-384", OfflineCmsAlgorithmPolicy.digestName(SHA384.id))
        assertEquals("SHA-512", OfflineCmsAlgorithmPolicy.digestName(SHA512.id))

        listOf(MD5_OID, SHA1_OID, SHA224_OID, SHA3_256_OID, UNKNOWN_OID, "").forEach { oid ->
            assertNull("Unexpected digest name for $oid", OfflineCmsAlgorithmPolicy.digestName(oid))
        }
    }

    @Test
    fun validateDigestIdentifierAcceptsNullOrAbsentParametersAndRejectsOthers() {
        ALLOWED_DIGESTS.forEach { oid ->
            OfflineCmsAlgorithmPolicy.validateDigestIdentifier(AlgorithmIdentifier(oid))
            OfflineCmsAlgorithmPolicy.validateDigestIdentifier(AlgorithmIdentifier(oid, DERNull.INSTANCE))
            listOf(
                AlgorithmIdentifier(oid, ASN1Integer(1L)),
                AlgorithmIdentifier(oid, DEROctetString(byteArrayOf(1))),
                AlgorithmIdentifier(oid, DERSequence()),
            ).forEach { badParams ->
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsAlgorithmPolicy.validateDigestIdentifier(badParams)
                }
            }
        }

        listOf(MD5_OID, SHA1_OID, SHA224_OID, UNKNOWN_OID).forEach { oid ->
            val asn1Oid = ASN1ObjectIdentifier(oid)
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validateDigestIdentifier(AlgorithmIdentifier(asn1Oid))
            }
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validateDigestIdentifier(
                    AlgorithmIdentifier(asn1Oid, DERNull.INSTANCE),
                )
            }
        }
    }

    @Test
    fun validateSignerAlgorithmsEnforcesExactAllowedPairs() {
        val digestPool = ALLOWED_DIGESTS.map { it.id } + listOf(MD5_OID, SHA1_OID, SHA224_OID, UNKNOWN_OID)
        val signaturePool = ALLOWED_SIGNATURES.map { it.id } + listOf(
            SHA1_RSA_OID,
            RSASSA_PSS_OID,
            ECDSA_SHA1_OID,
            ED25519_OID,
            UNKNOWN_OID,
        )

        for (digestOid in digestPool) {
            for (signatureOid in signaturePool) {
                if ((digestOid to signatureOid) in ALLOWED_PAIRS) {
                    OfflineCmsAlgorithmPolicy.validateSignerAlgorithms(digestOid, signatureOid)
                } else {
                    assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                        OfflineCmsAlgorithmPolicy.validateSignerAlgorithms(digestOid, signatureOid)
                    }
                }
            }
        }
    }

    @Test
    fun validatePublicKeyMatchesAlgorithmFamilyAndCurve() {
        val rsaKey = OfflineCmsFixtures.signer("SHA256withRSA", "RSA").keyPair.public
        val p256Key = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256r1").keyPair.public
        val p384Key = OfflineCmsFixtures.signer("SHA384withECDSA", "EC", "secp384r1").keyPair.public
        val p521Key = OfflineCmsFixtures.signer("SHA512withECDSA", "EC", "secp521r1").keyPair.public
        val secp256k1Key = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256k1").keyPair.public

        val rsaPairs = listOf(
            SHA256.id to RSA_ENC.id,
            SHA384.id to RSA_ENC.id,
            SHA512.id to RSA_ENC.id,
            SHA256.id to RSA_SHA256.id,
            SHA384.id to RSA_SHA384.id,
            SHA512.id to RSA_SHA512.id,
        )
        rsaPairs.forEach { (digest, sig) ->
            OfflineCmsAlgorithmPolicy.validatePublicKey(digest, sig, rsaKey)
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validatePublicKey(digest, sig, p256Key)
            }
        }

        val ecPairs = listOf(
            Triple(SHA256.id, ECDSA_SHA256.id, p256Key),
            Triple(SHA384.id, ECDSA_SHA384.id, p384Key),
            Triple(SHA512.id, ECDSA_SHA512.id, p521Key),
        )
        ecPairs.forEach { (digest, sig, key) ->
            OfflineCmsAlgorithmPolicy.validatePublicKey(digest, sig, key)
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validatePublicKey(digest, sig, rsaKey)
            }
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validatePublicKey(digest, sig, secp256k1Key)
            }
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAlgorithmPolicy.validatePublicKey(SHA256.id, ECDSA_SHA256.id, p384Key)
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsAlgorithmPolicy.validatePublicKey(SHA1_OID, RSA_ENC.id, rsaKey)
        }
    }

    @Test
    fun validateSignedDataEnforcesDigestConsistencyAndSignatureParameters() {
        val sha256Alg = AlgorithmIdentifier(SHA256, DERNull.INSTANCE)
        val sha384Alg = AlgorithmIdentifier(SHA384)
        val sha1Alg = AlgorithmIdentifier(ASN1ObjectIdentifier(SHA1_OID))
        val rsaNullSig = AlgorithmIdentifier(RSA_ENC, DERNull.INSTANCE)
        val rsaAbsentSig = AlgorithmIdentifier(RSA_SHA256)
        val ec256Sig = AlgorithmIdentifier(ECDSA_SHA256)
        val ec384Sig = AlgorithmIdentifier(ECDSA_SHA384)

        listOf(
            signedData(emptyList(), emptyList()),
            signedData(listOf(sha256Alg), listOf(signerInfo(sha256Alg, rsaNullSig))),
            signedData(
                listOf(sha256Alg),
                listOf(signerInfo(sha256Alg, rsaAbsentSig), signerInfo(AlgorithmIdentifier(SHA256), ec256Sig)),
            ),
            signedData(
                listOf(sha256Alg, sha384Alg),
                listOf(signerInfo(sha256Alg, rsaNullSig), signerInfo(sha384Alg, ec384Sig)),
            ),
        ).forEach { OfflineCmsAlgorithmPolicy.validateSignedData(it) }

        listOf(
            signedData(listOf(sha256Alg, AlgorithmIdentifier(SHA256)), listOf(signerInfo(sha256Alg, rsaNullSig))),
            signedData(listOf(sha256Alg), listOf(signerInfo(sha384Alg, ec384Sig))),
            signedData(listOf(sha256Alg, sha384Alg), listOf(signerInfo(sha256Alg, rsaNullSig))),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsAlgorithmPolicy.validateSignedData(invalid)
            }
        }

        listOf(
            signedData(listOf(sha256Alg), listOf(signerInfo(sha256Alg, AlgorithmIdentifier(RSA_ENC, ASN1Integer(1L))))),
            signedData(
                listOf(sha256Alg),
                listOf(signerInfo(sha256Alg, AlgorithmIdentifier(ECDSA_SHA256, DERNull.INSTANCE))),
            ),
            signedData(listOf(sha1Alg), listOf(signerInfo(sha1Alg, rsaNullSig))),
        ).forEach { unsupported ->
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validateSignedData(unsupported)
            }
        }
    }

    @Test
    fun seededRandomOidPairsAndSignedDataPreservePolicyInvariants() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val syntheticDigest = "$SYNTHETIC_OID_PREFIX.${random.nextInt(1, RANDOM_OID_BOUND)}"
            val syntheticSig = "$SYNTHETIC_OID_PREFIX.${random.nextInt(1, RANDOM_OID_BOUND)}"
            val digests = ALLOWED_DIGESTS.map { it.id } + listOf(MD5_OID, SHA1_OID, syntheticDigest)
            val sigs = ALLOWED_SIGNATURES.map { it.id } + listOf(SHA1_RSA_OID, RSASSA_PSS_OID, syntheticSig)
            val digestOid = digests[random.nextInt(digests.size)]
            val sigOid = sigs[random.nextInt(sigs.size)]

            val expectedDigest = when (digestOid) {
                SHA256.id -> "SHA-256"
                SHA384.id -> "SHA-384"
                SHA512.id -> "SHA-512"
                else -> null
            }
            assertEquals(expectedDigest, OfflineCmsAlgorithmPolicy.digestName(digestOid))
            if ((digestOid to sigOid) in ALLOWED_PAIRS) {
                OfflineCmsAlgorithmPolicy.validateSignerAlgorithms(digestOid, sigOid)
            } else {
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsAlgorithmPolicy.validateSignerAlgorithms(digestOid, sigOid)
                }
            }

            val declaredList = ALLOWED_DIGESTS.filter { random.nextBoolean() }
            val usedList = ALLOWED_DIGESTS.filter { random.nextBoolean() }
            val declaredAlgs = declaredList.map { oid ->
                if (random.nextBoolean()) AlgorithmIdentifier(oid, DERNull.INSTANCE) else AlgorithmIdentifier(oid)
            }
            val signers = usedList.map { oid ->
                signerInfo(AlgorithmIdentifier(oid), AlgorithmIdentifier(RSA_ENC, DERNull.INSTANCE))
            }
            val data = signedData(declaredAlgs, signers)
            if (declaredList.toSet() == usedList.toSet()) {
                OfflineCmsAlgorithmPolicy.validateSignedData(data)
            } else {
                assertThrows(IllegalArgumentException::class.java) {
                    OfflineCmsAlgorithmPolicy.validateSignedData(data)
                }
            }
        }
    }

    private fun signedData(
        digests: List<AlgorithmIdentifier>,
        signers: List<SignerInfo>,
    ): SignedData {
        val digestVector = ASN1EncodableVector().apply { digests.forEach { add(it) } }
        val signerVector = ASN1EncodableVector().apply { signers.forEach { add(it) } }
        return SignedData(
            ASN1Integer(1L),
            DERSet(digestVector),
            ContentInfo(CMSObjectIdentifiers.data, DEROctetString(byteArrayOf())),
            null,
            null,
            DERSet(signerVector),
        )
    }

    private fun signerInfo(
        digest: AlgorithmIdentifier,
        signature: AlgorithmIdentifier,
    ): SignerInfo {
        val noAttributes: ASN1Set? = null
        return SignerInfo(
            SignerIdentifier(IssuerAndSerialNumber(X500Name("CN=Policy Test"), ASN1Integer(1L).value)),
            digest,
            noAttributes,
            signature,
            DEROctetString(byteArrayOf(1)),
            noAttributes,
        )
    }

    private companion object {
        const val SEED = 13021
        const val SAMPLES = 64
        const val RANDOM_OID_BOUND = 10_000
        const val SYNTHETIC_OID_PREFIX = "1.3.6.1.4.1.99999"
        const val MD5_OID = "1.2.840.113549.2.5"
        const val SHA1_OID = "1.3.14.3.2.26"
        const val SHA224_OID = "2.16.840.1.101.3.4.2.4"
        const val SHA3_256_OID = "2.16.840.1.101.3.4.2.8"
        const val SHA1_RSA_OID = "1.2.840.113549.1.1.5"
        const val RSASSA_PSS_OID = "1.2.840.113549.1.1.10"
        const val ECDSA_SHA1_OID = "1.2.840.10045.4.1"
        const val ED25519_OID = "1.3.101.112"
        const val UNKNOWN_OID = "1.2.3.4.5"

        val SHA256: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha256
        val SHA384: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha384
        val SHA512: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha512
        val RSA_ENC: ASN1ObjectIdentifier = PKCSObjectIdentifiers.rsaEncryption
        val RSA_SHA256: ASN1ObjectIdentifier = PKCSObjectIdentifiers.sha256WithRSAEncryption
        val RSA_SHA384: ASN1ObjectIdentifier = PKCSObjectIdentifiers.sha384WithRSAEncryption
        val RSA_SHA512: ASN1ObjectIdentifier = PKCSObjectIdentifiers.sha512WithRSAEncryption
        val ECDSA_SHA256: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA256
        val ECDSA_SHA384: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA384
        val ECDSA_SHA512: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA512

        val ALLOWED_DIGESTS = listOf(SHA256, SHA384, SHA512)
        val ALLOWED_SIGNATURES = listOf(
            RSA_ENC,
            RSA_SHA256,
            RSA_SHA384,
            RSA_SHA512,
            ECDSA_SHA256,
            ECDSA_SHA384,
            ECDSA_SHA512,
        )
        val ALLOWED_PAIRS = setOf(
            SHA256.id to RSA_ENC.id,
            SHA384.id to RSA_ENC.id,
            SHA512.id to RSA_ENC.id,
            SHA256.id to RSA_SHA256.id,
            SHA384.id to RSA_SHA384.id,
            SHA512.id to RSA_SHA512.id,
            SHA256.id to ECDSA_SHA256.id,
            SHA384.id to ECDSA_SHA384.id,
            SHA512.id to ECDSA_SHA512.id,
        )
    }
}
