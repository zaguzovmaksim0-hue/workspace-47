package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.certhealth.SyntheticPfx as Fixture
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers as Nist
import org.bouncycastle.asn1.ntt.NTTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.EncryptionScheme
import org.bouncycastle.asn1.pkcs.KeyDerivationFunc
import org.bouncycastle.asn1.pkcs.MacData
import org.bouncycastle.asn1.pkcs.PBES2Parameters
import org.bouncycastle.asn1.pkcs.PBKDF2Params
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers as Pkcs
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.pkcs.RC2CBCParameter
import org.bouncycastle.asn1.pkcs.SafeBag
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.pkcs.PKCS12SafeBag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PfxProtectionTest {
    @Test fun nativeBcLegacyStoresAlsoUseBerAndMayUseDifferentBagAlgorithms() {
        val chain = listOf(Fixture.leaf(key = Fixture.ec), Fixture.issuer, Fixture.root)
        for ((format, cipher) in mapOf(
            "PKCS12-3DES-40RC2" to Protection.PKCS12_RC2_40, "PKCS12-3DES-3DES" to Protection.PKCS12_3DES,
        )) {
            val report = report(Fixture.platform(Fixture.ec, chain, format))
            assertEquals(cipher, report.sections.single { it.certificateCount == 3 }.envelope.cipher)
            assertEquals(Protection.PKCS12_3DES, report.sections.flatMap { it.keyBags }.single().cipher)
            assertTrue(report.hasLegacyEncryption)
            assertFalse(report.partial)
            assertEquals(PathCheck.LOCALLY_VALID, report.certificates.single().chain.path)
        }
    }

    @Test fun pbes2ParametersDetermineCipherRatherThanTheOuterPbeOrMac() {
        val certs = listOf(Fixture.leaf(key = Fixture.ec))
        val variants = listOf(
            Nist.id_aes128_CBC to Protection.PBES2_AES_128_CBC,
            Nist.id_aes192_CBC to Protection.PBES2_AES_192_CBC,
            Nist.id_aes256_CBC to Protection.PBES2_AES_256_CBC,
            Pkcs.des_EDE3_CBC to Protection.PBES2_3DES,
            Pkcs.pbeWithSHAAnd128BitRC2_CBC to Protection.PKCS12_RC2_128,
            Pkcs.pbeWithSHAAnd2_KeyTripleDES_CBC to Protection.PKCS12_2KEY_3DES,
        )
        for ((oid, cipher) in variants) {
            val report = report(Fixture.pfx(certs, certCipher = oid))
            val section = report.sections.single()
            assertEquals(Encryption(cipher, 2048), section.envelope)
            assertEquals(SectionStatus.OPENED, section.status)
            assertEquals(1, section.certificateCount)
            assertEquals(cipher.legacy, report.hasLegacyEncryption)
        }
    }

    @Test fun unsupportedOrStillLockedSectionsDoNotImplyAnAesOnlyContainer() {
        val certs = listOf(Fixture.leaf())
        val hidden = report(Fixture.pfx(certs, listOf(Fixture.rsa), NTTObjectIdentifiers.id_camellia256_cbc))
        assertTrue(hidden.partial)
        assertTrue(hidden.certificates.isEmpty())
        assertEquals(SectionStatus.UNSUPPORTED, hidden.sections.last().status)
        assertEquals(Protection.UNKNOWN, hidden.sections.last().envelope.cipher)
        assertEquals(Protection.PBES2_AES_256_CBC, hidden.sections.first().keyBags.single().cipher)
        val closed = report(Fixture.pfx(certs, separateSectionPassword = true))
        assertEquals(SectionStatus.COULD_NOT_OPEN, closed.sections.single().status)
        assertTrue(closed.partial)
        assertTrue(closed.certificates.isEmpty())
        val extra = report(Fixture.pfx(certs, certCipher = null) {
            addData(PKCS12SafeBag(SafeBag(Pkcs.safeContentsBag, DERSequence())))
        })
        assertEquals(Protection.NONE, extra.sections.first().envelope.cipher)
        assertTrue(extra.partial)
        assertEquals(1, extra.sections.last().unexaminedBags)
    }

    @Test fun integrityIsRequiredAndNeverSubstitutedWithAnEmptyOrFallbackPassword() {
        val bytes = Fixture.pfx(listOf(Fixture.leaf()))
        try {
            val pfx = Pfx.getInstance(bytes)
            assertEquals(HealthFailure.MAC_REQUIRED, inspect(Pfx(pfx.authSafe, null).encoded))
            val emptyPasswordAttempt = inspect(bytes.copyOf(), password = charArrayOf())
            assertEquals(HealthFailure.INVALID_PASSWORD_OR_CONTAINER, emptyPasswordAttempt)
            assertEquals(HealthFailure.INVALID_PASSWORD_OR_CONTAINER, inspect(bytes + byteArrayOf(0)))
            val mac = pfx.macData
            val excessive = MacData(mac.mac, mac.salt, 1_200_001)
            assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(Pfx(pfx.authSafe, excessive).encoded))
            val wrongSalt = mac.salt.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
            val changed = MacData(mac.mac, wrongSalt, mac.iterationCount.toInt())
            assertEquals(HealthFailure.INVALID_PASSWORD_OR_CONTAINER, inspect(Pfx(pfx.authSafe, changed).encoded))
        } finally {
            bytes.fill(0)
        }
    }

    @Test fun inputAndCertificateLimitsApplyBeforeAnyIdentityIsReported() {
        val leaf = Fixture.leaf()
        val repeated = Fixture.pfx(List(17) { leaf })
        assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(repeated))
        val tooManySections = Fixture.pfx(List(17) { leaf }, certCipher = null)
        assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(tooManySections))
        val tooManyBags = Fixture.pfx(List(65) { leaf })
        assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(tooManyBags))
        val password = CharArray(OfflineCertificateHealth.MAX_PASSWORD_CHARS + 1) { 'x' }
        assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(byteArrayOf(1), password = password))
    }

    @Test fun contradictoryParametersCannotReceiveAnAes256LabelOrStartCostlyDerivation() {
        val budget = PfxBudget()
        assertThrows(IllegalArgumentException::class.java) { budget.protection(aes(ivSize = 15)) }
        assertThrows(IllegalArgumentException::class.java) { budget.protection(aes(keySize = 16)) }
        assertThrows(InspectionLimit::class.java) { budget.protection(aes(iterations = Int.MAX_VALUE)) }
        assertEquals(Protection.UNKNOWN, budget.protection(aes(kdf = ASN1ObjectIdentifier("1.2.3.4.5"))).cipher)
        repeat(3) { budget.protection(aes(iterations = 1_000_000)) }
        assertThrows(InspectionLimit::class.java) { budget.protection(aes(iterations = 1)) }
    }

    @Test fun pbes2Rc2IsARecognizedLegacyDeclarationWithoutGuessingKeyBits() {
        val kdf = KeyDerivationFunc(Pkcs.id_PBKDF2, PBKDF2Params(ByteArray(16), 2048))
        val scheme = EncryptionScheme(Pkcs.RC2_CBC, RC2CBCParameter(58, ByteArray(8)))
        val id = AlgorithmIdentifier(Pkcs.id_PBES2, PBES2Parameters(kdf, scheme))
        val declaration = PfxBudget().protection(id)
        assertEquals(Protection.PBES2_RC2, declaration.cipher)
        assertTrue(declaration.cipher.legacy)
    }

    private fun aes(
        keySize: Int = 32,
        ivSize: Int = 16,
        iterations: Int = 2048,
        kdf: ASN1ObjectIdentifier = Pkcs.id_PBKDF2,
    ): AlgorithmIdentifier {
        val pbkdf = KeyDerivationFunc(kdf, PBKDF2Params(ByteArray(16), iterations, keySize))
        val scheme = EncryptionScheme(Nist.id_aes256_CBC, DEROctetString(ByteArray(ivSize)))
        return AlgorithmIdentifier(Pkcs.id_PBES2, PBES2Parameters(pbkdf, scheme))
    }
}
