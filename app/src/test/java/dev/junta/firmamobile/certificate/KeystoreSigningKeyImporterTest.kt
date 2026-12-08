package dev.junta.firmamobile.certificate

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.jcaName
import dev.junta.firmamobile.signing.syntheticIdentity
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Security
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KeystoreSigningKeyImporterTest {
    private val provider = HardwareKeyProvider()
    private val identity = syntheticIdentity()

    @Before fun installProvider() {
        check(Security.insertProviderAt(provider, 1) == 1)
    }

    @After fun removeProvider() {
        Security.removeProvider(provider.name)
    }

    @Test fun strongBoxKeySignsEveryAlgorithmThroughSha256OrDigestInfo() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = true)

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = false)

        val imported = result as SigningKeyImportResult.Imported
        assertEquals(KeystoreSecurityLevel.STRONGBOX, imported.securityLevel)
        assertTrue(imported.alias.startsWith(KeystoreSigningKeyImporter.ALIAS_PREFIX))
        assertEquals(listOf(KeystorePlacement.STRONGBOX), backend.placements)
        assertEquals(setOf("SHA256withRSA", "NONEwithRSA"), provider.usedAlgorithms.toSet())
        assertTrue(backend.deleted.isEmpty())
    }

    @Test fun strongBoxRefusalNeedsConsentBeforeTrustedEnvironment() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = true, strongBoxRejects = true)

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = false)

        assertEquals(SigningKeyImportResult.StrongBoxUnsuitable, result)
        assertEquals(listOf(KeystorePlacement.STRONGBOX), backend.placements)
        assertTrue(backend.keys.isEmpty())
    }

    @Test fun consentedFallbackImportsIntoTrustedEnvironment() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = true, strongBoxRejects = true)

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = true)

        assertEquals(KeystoreSecurityLevel.TRUSTED_ENVIRONMENT, (result as SigningKeyImportResult.Imported).securityLevel)
        assertEquals(listOf(KeystorePlacement.STRONGBOX, KeystorePlacement.DEFAULT), backend.placements)
        assertEquals(setOf(result.alias), backend.keys.keys)
    }

    @Test fun strongBoxWithoutDigestNoneIsUnsuitableAndItsAliasIsDeleted() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = true, strongBoxAlgorithms = setOf("SHA256withRSA"))

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = false)

        assertEquals(SigningKeyImportResult.StrongBoxUnsuitable, result)
        assertEquals(1, backend.deleted.size)
        assertTrue(backend.keys.isEmpty())
    }

    @Test fun missingStrongBoxNeverImportsWithoutConsent() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = false)

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = false)

        assertEquals(SigningKeyImportResult.StrongBoxUnsuitable, result)
        assertTrue(backend.placements.isEmpty())
    }

    @Test fun exportableOrSoftwareKeysAreRejectedAndRemoved() {
        val exportable = FakeSigningKeyStoreBackend(strongBoxAvailable = false, exportable = true)
        val software = FakeSigningKeyStoreBackend(strongBoxAvailable = false, defaultLevel = KeystoreSecurityLevel.SOFTWARE)

        assertEquals(
            SigningKeyImportResult.Failed(SigningKeyImportFailure.KEY_EXPORTABLE),
            KeystoreSigningKeyImporter(exportable).importIdentity(identity, allowTrustedEnvironment = true),
        )
        assertEquals(
            SigningKeyImportResult.Failed(SigningKeyImportFailure.NOT_HARDWARE_BACKED),
            KeystoreSigningKeyImporter(software).importIdentity(identity, allowTrustedEnvironment = true),
        )
        assertTrue(exportable.keys.isEmpty() && software.keys.isEmpty())
    }

    @Test fun keyThatDoesNotMatchTheCertificateFailsTheChallenge() {
        val backend = FakeSigningKeyStoreBackend(strongBoxAvailable = false, substituteKey = true)

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = true)

        assertEquals(SigningKeyImportResult.Failed(SigningKeyImportFailure.CHALLENGE_FAILED), result)
        assertTrue(backend.keys.isEmpty())
    }

    @Test fun digestInfoRouteProducesStandardPkcs1Signatures() {
        val key = identity.withPrivateKey { it }
        val data = "documento".toByteArray()
        for (algorithm in SigningAlgorithm.entries.filter { !it.name.endsWith("_ECDSA") }) {
            val viaDigestInfo = Signature.getInstance("NONEwithRSA", BouncyCastleProvider()).run {
                initSign(key)
                update(KeystoreRsaSigning.digestInfo(algorithm, data))
                sign()
            }
            val direct = Signature.getInstance(algorithm.jcaName(), BouncyCastleProvider()).run {
                initSign(key)
                update(data)
                sign()
            }
            assertArrayEquals(algorithm.name, direct, viaDigestInfo)
        }
    }

    @Test fun nonRsaCertificatesAreNotImported() {
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val ecIdentity = UnlockedIdentity(ec.private, selfSigned(ec), emptyList(), identity.summary)

        val result = KeystoreSigningKeyImporter(FakeSigningKeyStoreBackend(strongBoxAvailable = true))
            .importIdentity(ecIdentity, allowTrustedEnvironment = true)

        assertEquals(SigningKeyImportResult.Failed(SigningKeyImportFailure.UNSUPPORTED_KEY), result)
    }

    @Test fun exportableKeyEncodingIsWipedBeforeRejection() {
        val retainedEncoding = byteArrayOf(0x30, 0x7f, 0x01, 0x55, 0x42, 0x6a)
        val fakeKey = object : java.security.PrivateKey {
            override fun getAlgorithm(): String = "RSA"
            override fun getFormat(): String = "PKCS#8"
            override fun getEncoded(): ByteArray = retainedEncoding
        }
        val deleted = mutableListOf<String>()
        val backend = object : SigningKeyStoreBackend {
            override val strongBoxAvailable: Boolean = false
            override fun importKey(
                alias: String,
                key: java.security.PrivateKey,
                chain: List<X509Certificate>,
                placement: KeystorePlacement,
            ) = Unit
            override fun privateKey(alias: String): java.security.PrivateKey = fakeKey
            override fun securityLevel(alias: String) = KeystoreSecurityLevel.TRUSTED_ENVIRONMENT
            override fun certificateChain(alias: String) = emptyList<X509Certificate>()
            override fun aliases() = emptySet<String>()
            override fun delete(alias: String) { deleted += alias }
        }

        val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = true)

        assertEquals(SigningKeyImportResult.Failed(SigningKeyImportFailure.KEY_EXPORTABLE), result)
        assertEquals(1, deleted.size)
        assertTrue(retainedEncoding.all { it == 0.toByte() })
    }

    @Test fun nonSpecificStrongBoxPlacementNeverBecomesAnImportedRecord() {
        val possible = listOf(KeystoreSecurityLevel.TRUSTED_ENVIRONMENT, KeystoreSecurityLevel.SECURE_HARDWARE_UNSPECIFIED)
        val cases = possible.flatMap { level -> listOf(false, true).map { consent -> level to consent } }
        for ((reported, consent) in cases.shuffled(kotlin.random.Random(8232026))) {
            val fake = FakeSigningKeyStoreBackend(strongBoxAvailable = true)
            val backend = object : SigningKeyStoreBackend by fake {
                override fun securityLevel(alias: String) = if (fake.placements.last() == KeystorePlacement.STRONGBOX) {
                    reported
                } else {
                    fake.securityLevel(alias)
                }
            }
            val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment = consent)
            if (consent) {
                val imported = result as SigningKeyImportResult.Imported
                assertEquals(KeystoreSecurityLevel.TRUSTED_ENVIRONMENT, imported.securityLevel)
                assertEquals(listOf(KeystorePlacement.STRONGBOX, KeystorePlacement.DEFAULT), fake.placements)
                assertEquals(setOf(imported.alias), fake.keys.keys)
            } else {
                assertEquals(SigningKeyImportResult.StrongBoxUnsuitable, result)
                assertEquals(listOf(KeystorePlacement.STRONGBOX), fake.placements)
                assertTrue(fake.keys.isEmpty())
            }
            assertEquals(1, fake.deleted.size)
        }
    }

    @Test fun unspecifiedDefaultHardwareNeverCreatesAnUnpersistableRecord() {
        val fake = FakeSigningKeyStoreBackend(false, defaultLevel = KeystoreSecurityLevel.SECURE_HARDWARE_UNSPECIFIED)
        assertEquals(SigningKeyImportResult.Failed(SigningKeyImportFailure.NOT_HARDWARE_BACKED),
            KeystoreSigningKeyImporter(fake).importIdentity(identity, allowTrustedEnvironment = true))
        assertTrue(fake.keys.isEmpty())
    }

    @Test fun retainsNoChallengeBytesAfterSuccessfulOrRejectedImport() {
        for (supported in listOf(true, false)) {
            val fake = FakeSigningKeyStoreBackend(true,
                strongBoxAlgorithms = if (supported) setOf("SHA256withRSA", "NONEwithRSA") else emptySet())
            val generated = mutableListOf<ByteArray>()
            val entropy = kotlin.random.Random(52731)
            val random = object : java.security.SecureRandom() {
                override fun nextBytes(bytes: ByteArray) {
                    entropy.nextBytes(bytes)
                    if (bytes.size == 32) generated += bytes
                }
            }
            val result = KeystoreSigningKeyImporter(fake, random).importIdentity(identity, false)
            assertEquals(supported, result is SigningKeyImportResult.Imported)
            assertTrue(generated.isNotEmpty())
            assertTrue(generated.all { bytes -> bytes.all { it == 0.toByte() } })
        }
    }

    private fun selfSigned(keyPair: KeyPair): X509Certificate {
        val name = X500Name("CN=EC sintetico")
        val holder = JcaX509v3CertificateBuilder(
            name, BigInteger.ONE, Date(0), Date(4_102_444_800_000), name, keyPair.public,
        ).build(JcaContentSignerBuilder("SHA256withECDSA").build(keyPair.private))
        return JcaX509CertificateConverter().getCertificate(holder)
    }
}
