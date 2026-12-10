package dev.junta.firmamobile.verification

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECParameterSpec
import java.security.spec.ECPublicKeySpec
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.IssuerAndSerialNumber
import org.bouncycastle.asn1.cms.SignerIdentifier
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cms.SignerId
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsEcDomainPolicyTest {
    private val p256 = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256r1")
    private val p384 = OfflineCmsFixtures.signer("SHA384withECDSA", "EC", "secp384r1")
    private val p521 = OfflineCmsFixtures.signer("SHA512withECDSA", "EC", "secp521r1")
    private val secp256k1 = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp256k1")
    private val secp224r1 = OfflineCmsFixtures.signer("SHA256withECDSA", "EC", "secp224r1")
    private val rsa = OfflineCmsFixtures.signer("SHA256withRSA", "RSA")

    @Test
    fun validatePublicKeyAcceptsMatchingNistCurvesAndRejectsMismatches() {
        val keys = listOf(p256.keyPair.public, p384.keyPair.public, p521.keyPair.public)
        for (profileIndex in NIST_PROFILES.indices) {
            val (digest, sig) = NIST_PROFILES[profileIndex]
            for (keyIndex in keys.indices) {
                if (profileIndex == keyIndex) {
                    OfflineCmsEcDomainPolicy.validatePublicKey(digest.id, sig.id, keys[keyIndex])
                } else {
                    assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                        OfflineCmsEcDomainPolicy.validatePublicKey(digest.id, sig.id, keys[keyIndex])
                    }
                }
            }
        }

        val badPairs = listOf(
            SHA256.id to ECDSA_SHA384.id,
            SHA384.id to ECDSA_SHA256.id,
            SHA512.id to ECDSA_SHA384.id,
            SHA256.id to PKCSObjectIdentifiers.rsaEncryption.id,
            SHA256.id to UNKNOWN_OID,
            UNKNOWN_OID to ECDSA_SHA256.id,
        )
        badPairs.forEach { (digest, sig) ->
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsEcDomainPolicy.validatePublicKey(digest, sig, p256.keyPair.public)
            }
        }
    }

    @Test
    fun validatePublicKeyRejectsWeakCurvesNonEcKeysAndAlteredParameters() {
        val rejectedKeys = listOf(
            secp256k1.keyPair.public,
            secp224r1.keyPair.public,
            rsa.keyPair.public,
        )
        NIST_PROFILES.forEach { (digest, sig) ->
            rejectedKeys.forEach { key ->
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsEcDomainPolicy.validatePublicKey(digest.id, sig.id, key)
                }
            }
        }

        val base = p256.keyPair.public as ECPublicKey
        val baseParams = base.params
        val alteredCofactor = ECParameterSpec(
            baseParams.curve,
            baseParams.generator,
            baseParams.order,
            baseParams.cofactor + 1,
        )
        val alteredOrder = ECParameterSpec(
            baseParams.curve,
            baseParams.generator,
            baseParams.order.add(BigInteger.ONE),
            baseParams.cofactor,
        )
        listOf(alteredCofactor, alteredOrder, null).forEach { customParams ->
            val fakeKey = object : ECPublicKey by base {
                override fun getParams(): ECParameterSpec? = customParams
            }
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsEcDomainPolicy.validatePublicKey(SHA256.id, ECDSA_SHA256.id, fakeKey)
            }
        }
    }

    @Test
    fun validateDeclaredSignerDomainsAcceptsNamedCurvesByIssuerSerialAndSki() {
        val signers = listOf(p256, p384, p521)
        for (index in signers.indices) {
            val (digest, sig) = NIST_PROFILES[index]
            val material = signers[index]
            val holder = X509CertificateHolder(material.certificate.encoded)
            val decoyExplicit = explicitCertHolder(material, EXPLICIT_SERIAL_BASE + index)

            val issuerSid = SignerIdentifier(IssuerAndSerialNumber(holder.issuer, holder.serialNumber))
            val skiBytes = MessageDigest.getInstance("SHA-1").digest(material.certificate.publicKey.encoded)
            val skiSid = SignerIdentifier(DEROctetString(skiBytes))

            listOf(issuerSid, skiSid).forEach { sid ->
                val signerSet = DERSet(ecSignerInfo(digest, sig, sid))
                OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(signerSet, listOf(holder))
                OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(signerSet, listOf(decoyExplicit, holder))
                OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(signerSet, listOf(holder, decoyExplicit))
            }
        }
    }

    @Test
    fun validateDeclaredSignerDomainsRejectsExplicitUnknownWrongCurveAndNonEcSpki() {
        val signers = listOf(p256, p384, p521)
        for (index in signers.indices) {
            val (digest, sig) = NIST_PROFILES[index]
            val material = signers[index]
            val explicitHolder = explicitCertHolder(material, EXPLICIT_SERIAL_REJECT_BASE + index)
            val explicitSid = SignerIdentifier(
                IssuerAndSerialNumber(explicitHolder.issuer, explicitHolder.serialNumber),
            )
            val explicitSki = SignerIdentifier(
                DEROctetString(
                    MessageDigest.getInstance("SHA-1").digest(explicitHolder.subjectPublicKeyInfo.encoded),
                ),
            )
            listOf(explicitSid, explicitSki).forEach { sid ->
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(
                        DERSet(ecSignerInfo(digest, sig, sid)),
                        listOf(explicitHolder),
                    )
                }
            }
        }

        val unknownCurveHolder = unknownCurveCertHolder(UNKNOWN_CURVE_SERIAL)
        val wrongCurveHolders = listOf(
            X509CertificateHolder(p384.certificate.encoded),
            X509CertificateHolder(secp256k1.certificate.encoded),
            X509CertificateHolder(rsa.certificate.encoded),
            unknownCurveHolder,
        )
        wrongCurveHolders.forEach { holder ->
            val selector = SignerId(holder.issuer, holder.serialNumber)
            assertEquals(holder, listOf(holder).singleOrNull(selector::match))
            val sid = SignerIdentifier(IssuerAndSerialNumber(holder.issuer, holder.serialNumber))
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(
                    DERSet(ecSignerInfo(SHA256, ECDSA_SHA256, sid)),
                    listOf(holder),
                )
            }
        }
    }

    @Test
    fun validateDeclaredSignerDomainsSkipsNonEcMissingAndAmbiguousSigners() {
        val rsaHolder = X509CertificateHolder(rsa.certificate.encoded)
        val p256Holder = X509CertificateHolder(p256.certificate.encoded)
        val explicitP256 = explicitCertHolder(p256, EXPLICIT_SERIAL_SKIP)

        val rsaSid = SignerIdentifier(IssuerAndSerialNumber(rsaHolder.issuer, rsaHolder.serialNumber))
        val rsaSigner = ecSignerInfo(SHA256, PKCSObjectIdentifiers.rsaEncryption, rsaSid)
        OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(
            DERSet(rsaSigner),
            listOf(rsaHolder, explicitP256),
        )

        val p256Sid = SignerIdentifier(IssuerAndSerialNumber(p256Holder.issuer, p256Holder.serialNumber))
        val p256Signer = ecSignerInfo(SHA256, ECDSA_SHA256, p256Sid)
        OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(DERSet(p256Signer), emptyList())
        OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(DERSet(p256Signer), listOf(rsaHolder))

        val duplicateSameSerial = explicitCertHolder(p256, p256.certificate.serialNumber.longValueExact())
        OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(
            DERSet(p256Signer),
            listOf(p256Holder, duplicateSameSerial),
        )
    }

    @Test
    fun seededRandomCurveAndSignerDomainCombinationsMatchOracle() {
        val random = Random(SEED)
        val materials = listOf(p256, p384, p521, secp256k1, rsa)
        val holders = materials.map { X509CertificateHolder(it.certificate.encoded) }
        val explicitHolders = listOf(p256, p384, p521).mapIndexed { index, mat ->
            explicitCertHolder(mat, EXPLICIT_SERIAL_PROP_BASE + index)
        }

        repeat(SAMPLES) {
            val profileIndex = random.nextInt(NIST_PROFILES.size)
            val (digest, sig) = NIST_PROFILES[profileIndex]
            val materialIndex = random.nextInt(materials.size)
            val keyMatches = materialIndex == profileIndex

            if (keyMatches) {
                OfflineCmsEcDomainPolicy.validatePublicKey(digest.id, sig.id, materials[materialIndex].keyPair.public)
            } else {
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsEcDomainPolicy.validatePublicKey(
                        digest.id,
                        sig.id,
                        materials[materialIndex].keyPair.public,
                    )
                }
            }

            val useExplicit = materialIndex < NIST_PROFILES.size && random.nextBoolean()
            val targetHolder = if (useExplicit) explicitHolders[materialIndex] else holders[materialIndex]
            val useSki = random.nextBoolean()
            val sid = if (useSki) {
                SignerIdentifier(
                    DEROctetString(
                        MessageDigest.getInstance("SHA-1").digest(targetHolder.subjectPublicKeyInfo.encoded),
                    ),
                )
            } else {
                SignerIdentifier(IssuerAndSerialNumber(targetHolder.issuer, targetHolder.serialNumber))
            }
            val bag = mutableListOf(targetHolder)
            if (random.nextBoolean()) {
                val decoy = explicitHolders[(profileIndex + 1) % NIST_PROFILES.size]
                if (decoy.serialNumber != targetHolder.serialNumber) bag.add(decoy)
            }
            bag.shuffle(random)

            val signerSet = DERSet(ecSignerInfo(digest, sig, sid))
            if (keyMatches && !useExplicit) {
                OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(signerSet, bag)
            } else {
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsEcDomainPolicy.validateDeclaredSignerDomains(signerSet, bag)
                }
            }
        }
    }

    private fun ecSignerInfo(
        digest: ASN1ObjectIdentifier,
        signature: ASN1ObjectIdentifier,
        sid: SignerIdentifier,
    ): SignerInfo {
        val noAttributes: ASN1Set? = null
        return SignerInfo(
            sid,
            AlgorithmIdentifier(digest),
            noAttributes,
            AlgorithmIdentifier(signature),
            DEROctetString(byteArrayOf(1)),
            noAttributes,
        )
    }

    private fun explicitCertHolder(
        material: OfflineCmsSignerMaterial,
        serial: Long,
    ): X509CertificateHolder {
        val pub = material.keyPair.public as ECPublicKey
        val numbers = pub.params.run { ECParameterSpec(curve, generator, order, cofactor) }
        val explicit = KeyFactory.getInstance("EC", OfflineCmsFixtures.provider)
            .generatePublic(ECPublicKeySpec(pub.w, numbers))
        assertTrue(SubjectPublicKeyInfo.getInstance(explicit.encoded).algorithm.parameters is ASN1Sequence)
        val pair = KeyPair(explicit, material.keyPair.private)
        val cert = OfflineCmsFixtures.certificate(pair, serial)
        return X509CertificateHolder(cert.encoded)
    }

    private fun unknownCurveCertHolder(serial: Long): X509CertificateHolder {
        val baseHolder = X509CertificateHolder(p256.certificate.encoded)
        val unknownSpki = SubjectPublicKeyInfo(
            AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, ASN1ObjectIdentifier(UNKNOWN_OID)),
            baseHolder.subjectPublicKeyInfo.publicKeyData.bytes,
        )
        val signer = JcaContentSignerBuilder("SHA256withECDSA")
            .setProvider(OfflineCmsFixtures.provider)
            .build(p256.keyPair.private)
        return X509v3CertificateBuilder(
            baseHolder.issuer,
            BigInteger.valueOf(serial),
            Date(0L),
            Date(CERT_END_MILLIS),
            baseHolder.subject,
            unknownSpki,
        ).build(signer)
    }

    private companion object {
        const val SEED = 13021
        const val SAMPLES = 64
        const val EXPLICIT_SERIAL_BASE = 50_000L
        const val EXPLICIT_SERIAL_REJECT_BASE = 60_000L
        const val EXPLICIT_SERIAL_SKIP = 70_000L
        const val EXPLICIT_SERIAL_PROP_BASE = 80_000L
        const val UNKNOWN_CURVE_SERIAL = 90_000L
        const val CERT_END_MILLIS = 4_102_444_800_000L
        const val UNKNOWN_OID = "1.2.3.4.5"

        val SHA256: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha256
        val SHA384: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha384
        val SHA512: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_sha512
        val ECDSA_SHA256: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA256
        val ECDSA_SHA384: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA384
        val ECDSA_SHA512: ASN1ObjectIdentifier = X9ObjectIdentifiers.ecdsa_with_SHA512

        val NIST_PROFILES = listOf(
            SHA256 to ECDSA_SHA256,
            SHA384 to ECDSA_SHA384,
            SHA512 to ECDSA_SHA512,
        )
    }
}
