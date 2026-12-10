package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.PrivateKeyAccessGate
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.math.BigInteger
import java.security.PrivateKey
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECParameterSpec
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeIdentityKeyCheckTest {
    @Test
    fun rsaIdentityAcceptedOnlyForRsaAlgorithmsAndNeverReadsEncodedKey() {
        val check = NativeIdentityKeyCheck()
        val rsa = freshSyntheticIdentity()
        val nonExportable = nonExportableSyntheticIdentity()

        for (algorithm in SigningAlgorithm.entries) {
            val expected = algorithm.ecAlgorithm() == null
            assertEquals("RSA mismatch for $algorithm", expected, check.accepts(rsa, algorithm))
            assertEquals(
                "Non-exportable RSA mismatch for $algorithm",
                expected,
                check.accepts(nonExportable.identity, algorithm),
            )
        }
        assertEquals(0, nonExportable.encodedReads.get())
    }

    @Test
    fun ecIdentitiesAcceptedOnlyForMatchingNamedCurveAlgorithm() {
        val check = NativeIdentityKeyCheck()
        val cases = listOf(
            syntheticEcIdentity("secp256r1") to SigningAlgorithm.SHA256_WITH_ECDSA,
            syntheticEcIdentity("secp384r1") to SigningAlgorithm.SHA384_WITH_ECDSA,
            syntheticEcIdentity("secp521r1") to SigningAlgorithm.SHA512_WITH_ECDSA,
            syntheticEcIdentity("secp224r1") to null,
        )

        for ((identity, expectedAlgorithm) in cases) {
            for (algorithm in SigningAlgorithm.entries) {
                assertEquals(
                    "EC curve check failed for $algorithm",
                    algorithm == expectedAlgorithm,
                    check.accepts(identity, algorithm),
                )
            }
        }
    }

    @Test
    fun rejectsMismatchedKeyAndCertificateCombinations() {
        val check = NativeIdentityKeyCheck()
        val p256A = syntheticEcIdentity("secp256r1")
        val p256B = syntheticEcIdentity("secp256r1")
        val p384 = syntheticEcIdentity("secp384r1")
        val rsa = freshSyntheticIdentity()

        val sameCurveMismatch = pairKeyWithCert(p256A, p256B)
        val crossCurveMismatch = pairKeyWithCert(p256A, p384)
        val rsaKeyEcCert = pairKeyWithCert(rsa, p256A)
        val ecKeyRsaCert = pairKeyWithCert(p256A, rsa)

        for (mismatch in listOf(sameCurveMismatch, crossCurveMismatch, rsaKeyEcCert, ecKeyRsaCert)) {
            for (algorithm in SigningAlgorithm.entries) {
                assertFalse("Mismatched identity must be rejected for $algorithm", check.accepts(mismatch, algorithm))
            }
        }
    }

    @Test
    fun cachesEcProofPerIdentityReferenceWhileGatingEveryCheckpoint() {
        val check = NativeIdentityKeyCheck()
        val source = syntheticEcIdentity("secp256r1")
        val scalarReads = AtomicInteger()
        val countingKey = source.withPrivateKey { CountingEcPrivateKey(it as ECPrivateKey, scalarReads) }
        val gateCalls = AtomicInteger()
        var gateOpen = true
        val gate = object : PrivateKeyAccessGate {
            override fun <T> access(privateKey: PrivateKey, block: (PrivateKey) -> T): T {
                gateCalls.incrementAndGet()
                check(gateOpen) { "Identity locked" }
                return block(privateKey)
            }
        }
        val identity = UnlockedIdentity(countingKey, source.certificate, source.chain, source.summary).gatedBy(gate)

        assertTrue(check.accepts(identity, SigningAlgorithm.SHA256_WITH_ECDSA))
        val firstReads = scalarReads.get()
        assertEquals(1, gateCalls.get())
        assertTrue("Initial proof should read scalar for validation and signing", firstReads >= 2)

        assertTrue(check.accepts(identity, SigningAlgorithm.SHA256_WITH_ECDSA))
        val cachedDelta = scalarReads.get() - firstReads
        assertEquals(2, gateCalls.get())
        assertEquals("Cached EC proof should skip provesEcIdentity signing", 1, cachedDelta)

        gateOpen = false
        assertFalse(check.accepts(identity, SigningAlgorithm.SHA256_WITH_ECDSA))
        assertEquals(3, gateCalls.get())

        gateOpen = true
        check.clear()
        val beforeClearRetry = scalarReads.get()
        assertTrue(check.accepts(identity, SigningAlgorithm.SHA256_WITH_ECDSA))
        assertTrue("clear() must force fresh EC proof", scalarReads.get() - beforeClearRetry > cachedDelta)

        val distinctInstance = UnlockedIdentity(countingKey, source.certificate, source.chain, source.summary)
        val beforeDistinct = scalarReads.get()
        assertTrue(check.accepts(distinctInstance, SigningAlgorithm.SHA256_WITH_ECDSA))
        assertTrue("Distinct identity reference must re-prove", scalarReads.get() - beforeDistinct > cachedDelta)
    }

    @Test
    fun switchingIdentityReplacesCachedProof() {
        val check = NativeIdentityKeyCheck()
        val source256 = syntheticEcIdentity("secp256r1")
        val reads256 = AtomicInteger()
        val key256 = source256.withPrivateKey { CountingEcPrivateKey(it as ECPrivateKey, reads256) }
        val id256 = UnlockedIdentity(key256, source256.certificate, source256.chain, source256.summary)
        val id384 = syntheticEcIdentity("secp384r1")

        assertTrue(check.accepts(id256, SigningAlgorithm.SHA256_WITH_ECDSA))
        assertTrue(check.accepts(id384, SigningAlgorithm.SHA384_WITH_ECDSA))

        val beforeReturn = reads256.get()
        assertTrue(check.accepts(id256, SigningAlgorithm.SHA256_WITH_ECDSA))
        assertTrue("Switching identity must evict prior cached proof", reads256.get() - beforeReturn >= 2)
    }

    @Test
    fun seededPropertyRandomTransitionsMatchGroundTruthOracle() {
        val random = Random(SEED)
        val check = NativeIdentityKeyCheck()
        val rsa = freshSyntheticIdentity()
        val p256 = syntheticEcIdentity("secp256r1")
        val p256Other = syntheticEcIdentity("secp256r1")
        val p384 = syntheticEcIdentity("secp384r1")
        val p521 = syntheticEcIdentity("secp521r1")
        val p224 = syntheticEcIdentity("secp224r1")

        val fixtures = listOf(
            GatedFixture(rsa, setOf(
                SigningAlgorithm.SHA1_WITH_RSA,
                SigningAlgorithm.SHA256_WITH_RSA,
                SigningAlgorithm.SHA384_WITH_RSA,
                SigningAlgorithm.SHA512_WITH_RSA,
            )),
            GatedFixture(p256, setOf(SigningAlgorithm.SHA256_WITH_ECDSA)),
            GatedFixture(p384, setOf(SigningAlgorithm.SHA384_WITH_ECDSA)),
            GatedFixture(p521, setOf(SigningAlgorithm.SHA512_WITH_ECDSA)),
            GatedFixture(p224, emptySet()),
            GatedFixture(pairKeyWithCert(p256, p256Other), emptySet()),
        )

        repeat(PROPERTY_STEPS) {
            when (random.nextInt(ACTION_BUCKETS)) {
                0 -> check.clear()
                1 -> {
                    val fixture = fixtures[random.nextInt(fixtures.size)]
                    fixture.open = !fixture.open
                }
                else -> {
                    val fixture = fixtures[random.nextInt(fixtures.size)]
                    val algorithm = SigningAlgorithm.entries[random.nextInt(SigningAlgorithm.entries.size)]
                    val expected = fixture.open && algorithm in fixture.validAlgorithms
                    assertEquals(expected, check.accepts(fixture.identity, algorithm))
                }
            }
        }
    }

    private fun pairKeyWithCert(keySource: UnlockedIdentity, certSource: UnlockedIdentity): UnlockedIdentity =
        keySource.withPrivateKey { key ->
            UnlockedIdentity(key, certSource.certificate, certSource.chain, certSource.summary)
        }

    private class GatedFixture(
        source: UnlockedIdentity,
        val validAlgorithms: Set<SigningAlgorithm>,
    ) {
        var open: Boolean = true
        val identity: UnlockedIdentity = source.gatedBy(object : PrivateKeyAccessGate {
            override fun <T> access(privateKey: PrivateKey, block: (PrivateKey) -> T): T {
                if (!open) throw SecurityException("Gate closed")
                return block(privateKey)
            }
        })
    }

    private class CountingEcPrivateKey(
        private val delegate: ECPrivateKey,
        private val scalarReads: AtomicInteger,
    ) : ECPrivateKey {
        override fun getAlgorithm(): String = delegate.algorithm
        override fun getFormat(): String? = delegate.format
        override fun getEncoded(): ByteArray? = delegate.encoded
        override fun getParams(): ECParameterSpec = delegate.params
        override fun getS(): BigInteger {
            scalarReads.incrementAndGet()
            return delegate.s
        }
    }

    private companion object {
        const val SEED = 13026
        const val PROPERTY_STEPS = 120
        const val ACTION_BUCKETS = 6
    }
}
