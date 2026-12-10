package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeWireSignatureAlgorithmTest {
    @Test
    fun parsesAllCanonicalWireAliasesCaseInsensitively() {
        for ((alias, expected) in CANONICAL_ALIASES) {
            assertEquals(expected, NativeWireSignatureAlgorithm.parse(alias))
            assertEquals(expected, NativeWireSignatureAlgorithm.parse(alias.uppercase(Locale.ROOT)))
        }
    }

    @Test
    fun parseUsesRootLocaleEvenUnderTurkishDefaultLocale() {
        val previousDefault = Locale.getDefault()
        val previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        val previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(NativeWireSignatureAlgorithm.SHA1, NativeWireSignatureAlgorithm.parse("SHA1WITHRSA"))
            assertEquals(NativeWireSignatureAlgorithm.SHA256, NativeWireSignatureAlgorithm.parse("SHA256WITHRSA"))
            assertEquals(NativeWireSignatureAlgorithm.ECDSA256, NativeWireSignatureAlgorithm.parse("SHA256WITHECDSA"))
        } finally {
            Locale.setDefault(previousDefault)
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
            Locale.setDefault(Locale.Category.FORMAT, previousFormat)
        }
    }

    @Test
    fun parseRejectsUnsupportedAndMalformedNames() {
        val rejected = listOf(
            "",
            " ",
            " sha256",
            "sha256 ",
            "SHA-256",
            "SHA1withECDSA",
            "MD5withRSA",
            "SHA224withRSA",
            "SHA224withECDSA",
            "ECDSA256",
            "NONEwithRSA",
            "SHA1W\u0130THRSA",
            "sha1w\u0131thrsa",
        )
        for (name in rejected) {
            val failure = runCatching { NativeWireSignatureAlgorithm.parse(name) }.exceptionOrNull()
            assertTrue("Expected IllegalStateException for '$name'", failure is IllegalStateException)
            assertEquals("Unsupported signature algorithm", failure?.message)
        }
    }

    @Test
    fun fromNominalIsBijectiveWithSigningAlgorithmEntries() {
        val seen = mutableSetOf<NativeWireSignatureAlgorithm>()
        for (algorithm in SigningAlgorithm.entries) {
            val wire = NativeWireSignatureAlgorithm.fromNominal(algorithm)
            assertEquals(algorithm, wire.nominal)
            assertTrue("Duplicate mapping for $algorithm", seen.add(wire))
        }
        assertEquals(NativeWireSignatureAlgorithm.entries.toSet(), seen)
    }

    @Test
    fun resolveMapsRsaAndEcCertificatesAccordingToDigestAndCurvePolicy() {
        val rsaCert = freshSyntheticIdentity().certificate
        val p256Cert = syntheticEcIdentity("secp256r1").certificate
        val p384Cert = syntheticEcIdentity("secp384r1").certificate
        val p521Cert = syntheticEcIdentity("secp521r1").certificate
        val p224Cert = syntheticEcIdentity("secp224r1").certificate

        assertEquals(SigningAlgorithm.SHA1_WITH_RSA, NativeWireSignatureAlgorithm.SHA1.resolve(rsaCert))
        assertEquals(SigningAlgorithm.SHA256_WITH_RSA, NativeWireSignatureAlgorithm.SHA256.resolve(rsaCert))
        assertEquals(SigningAlgorithm.SHA384_WITH_RSA, NativeWireSignatureAlgorithm.SHA384.resolve(rsaCert))
        assertEquals(SigningAlgorithm.SHA512_WITH_RSA, NativeWireSignatureAlgorithm.SHA512.resolve(rsaCert))
        assertNull(NativeWireSignatureAlgorithm.ECDSA256.resolve(rsaCert))
        assertNull(NativeWireSignatureAlgorithm.ECDSA384.resolve(rsaCert))
        assertNull(NativeWireSignatureAlgorithm.ECDSA512.resolve(rsaCert))

        assertNull(NativeWireSignatureAlgorithm.SHA1.resolve(p256Cert))
        assertEquals(SigningAlgorithm.SHA256_WITH_ECDSA, NativeWireSignatureAlgorithm.SHA256.resolve(p256Cert))
        assertEquals(SigningAlgorithm.SHA256_WITH_ECDSA, NativeWireSignatureAlgorithm.ECDSA256.resolve(p256Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA384.resolve(p256Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA512.resolve(p256Cert))

        assertEquals(SigningAlgorithm.SHA384_WITH_ECDSA, NativeWireSignatureAlgorithm.SHA384.resolve(p384Cert))
        assertEquals(SigningAlgorithm.SHA384_WITH_ECDSA, NativeWireSignatureAlgorithm.ECDSA384.resolve(p384Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA256.resolve(p384Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA512.resolve(p384Cert))

        assertEquals(SigningAlgorithm.SHA512_WITH_ECDSA, NativeWireSignatureAlgorithm.SHA512.resolve(p521Cert))
        assertEquals(SigningAlgorithm.SHA512_WITH_ECDSA, NativeWireSignatureAlgorithm.ECDSA512.resolve(p521Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA256.resolve(p521Cert))
        assertNull(NativeWireSignatureAlgorithm.SHA384.resolve(p521Cert))

        for (entry in NativeWireSignatureAlgorithm.entries) {
            assertNull("Unsupported curve P-224 must be rejected by $entry", entry.resolve(p224Cert))
        }
    }

    @Test
    fun seededPropertyRandomCasingAndMutationsPreserveParseAndResolveInvariants() {
        val random = Random(SEED)
        val aliasList = CANONICAL_ALIASES.entries.toList()

        repeat(CASE_TRIALS) {
            val (canonical, expected) = aliasList[random.nextInt(aliasList.size)]
            val mixedCase = buildString(canonical.length) {
                for (ch in canonical) {
                    append(if (random.nextBoolean()) ch.uppercaseChar() else ch.lowercaseChar())
                }
            }
            assertEquals(expected, NativeWireSignatureAlgorithm.parse(mixedCase))
        }

        val validLower = CANONICAL_ALIASES.keys
        repeat(MUTATION_TRIALS) {
            val base = aliasList[random.nextInt(aliasList.size)].key
            val mutated = mutateWireName(base, random)
            if (mutated.lowercase(Locale.ROOT) in validLower) {
                assertNotNull(NativeWireSignatureAlgorithm.parse(mutated))
            } else {
                val failure = runCatching { NativeWireSignatureAlgorithm.parse(mutated) }.exceptionOrNull()
                assertTrue("Expected failure for '$mutated'", failure is IllegalStateException)
            }
        }

        val certs = listOf(
            freshSyntheticIdentity().certificate,
            syntheticEcIdentity("secp256r1").certificate,
            syntheticEcIdentity("secp384r1").certificate,
            syntheticEcIdentity("secp521r1").certificate,
            syntheticEcIdentity("secp224r1").certificate,
        )
        repeat(RESOLVE_TRIALS) {
            val wire = NativeWireSignatureAlgorithm.entries[random.nextInt(NativeWireSignatureAlgorithm.entries.size)]
            val cert = certs[random.nextInt(certs.size)]
            val resolved = wire.resolve(cert)
            val isEc = cert.publicKey.algorithm.equals("EC", ignoreCase = true)
            if (resolved != null) {
                assertTrue(resolved.acceptsCertificate(cert))
                assertEquals(isEc, resolved.ecAlgorithm() != null)
            }
        }
    }

    private fun mutateWireName(base: String, random: Random): String = when (random.nextInt(MUTATION_KINDS)) {
        0 -> " $base"
        1 -> "$base "
        2 -> base.substring(0, random.nextInt(base.length)) + "-" + base.substring(random.nextInt(base.length))
        3 -> base + ALPHABET[random.nextInt(ALPHABET.length)]
        else -> {
            val idx = random.nextInt(base.length)
            base.removeRange(idx, idx + 1)
        }
    }

    private companion object {
        const val SEED = 13026
        const val CASE_TRIALS = 120
        const val MUTATION_TRIALS = 120
        const val RESOLVE_TRIALS = 120
        const val MUTATION_KINDS = 5
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789-_ "

        val CANONICAL_ALIASES = mapOf(
            "sha1" to NativeWireSignatureAlgorithm.SHA1,
            "sha1withrsa" to NativeWireSignatureAlgorithm.SHA1,
            "sha256" to NativeWireSignatureAlgorithm.SHA256,
            "sha256withrsa" to NativeWireSignatureAlgorithm.SHA256,
            "sha384" to NativeWireSignatureAlgorithm.SHA384,
            "sha384withrsa" to NativeWireSignatureAlgorithm.SHA384,
            "sha512" to NativeWireSignatureAlgorithm.SHA512,
            "sha512withrsa" to NativeWireSignatureAlgorithm.SHA512,
            "sha256withecdsa" to NativeWireSignatureAlgorithm.ECDSA256,
            "sha384withecdsa" to NativeWireSignatureAlgorithm.ECDSA384,
            "sha512withecdsa" to NativeWireSignatureAlgorithm.ECDSA512,
        )
    }
}
