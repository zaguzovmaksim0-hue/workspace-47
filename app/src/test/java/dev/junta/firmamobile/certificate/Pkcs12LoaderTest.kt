package dev.junta.firmamobile.certificate

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.time.Clock
import java.time.ZoneOffset
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Pkcs12LoaderTest {
    private val clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)

    @Test
    fun loadsOneValidRsaPrivateKeyEntryAndClearsInternalCopies() = runTest {
        val cleared = mutableSetOf<SensitiveCopyKind>()
        val loader = Pkcs12Loader(
            clock = clock,
            sensitiveCopyObserver = SensitiveCopyObserver { kind, allZero ->
                assertTrue("$kind was not zeroed", allZero)
                cleared += kind
            },
        )
        val bytes = TestCertificateFactory.validRsa()
        val password = TestCertificateFactory.password()
        val originalPassword = password.copyOf()

        val result = loader.load(ByteArrayInputStream(bytes), bytes.size.toLong(), password)

        val success = result as CertificateLoadResult.Success
        assertEquals("Persona de Prueba", success.identity.summary.ownerName)
        assertEquals("Persona de Prueba", success.identity.summary.issuerName)
        assertEquals(1, success.identity.chain.size)
        assertArrayEquals(originalPassword, password)
        assertEquals(
            setOf(
                SensitiveCopyKind.PASSWORD,
                SensitiveCopyKind.PKCS12_BYTES,
                SensitiveCopyKind.KEY_MATCH_CHALLENGE,
            ),
            cleared,
        )
    }

    @Test
    fun shortAndZeroLengthBulkReadsMakeProgressWithoutLosingBytes() = runTest {
        val bytes = TestCertificateFactory.validRsa()
        val random = kotlin.random.Random(12895)
        try {
            for (chunk in listOf(1, 23, 257) + List(5) { random.nextInt(1, 129) }) {
                val input = object : ByteArrayInputStream(bytes) {
                    var waitingForSingle = false
                    var zeroNext = true
                    override fun read(dst: ByteArray, off: Int, len: Int): Int {
                        check(!waitingForSingle) { "Bulk reader did not make progress" }
                        if (zeroNext) {
                            waitingForSingle = true
                            zeroNext = false
                            return 0
                        }
                        zeroNext = true
                        return super.read(dst, off, minOf(chunk, len))
                    }
                    override fun read(): Int {
                        waitingForSingle = false
                        return super.read()
                    }
                }
                val result = Pkcs12Loader(clock).load(input, null, TestCertificateFactory.password())
                assertEquals("Persona de Prueba", (result as CertificateLoadResult.Success).identity.summary.ownerName)
            }
        } finally {
            bytes.fill(0)
        }
    }

    @Test
    fun rejectsWrongPasswordWithoutLeakingAThrowableMessage() = runTest {
        val result = load(TestCertificateFactory.validRsa(), "incorrecta".toCharArray())

        assertFailure(CertificateErrorCode.INVALID_PASSWORD_OR_FILE, result)
    }

    @Test
    fun distinguishesWrongPrivateKeyPasswordAfterContainerAuthentication() = runTest {
        assertFailure(CertificateErrorCode.INVALID_PASSWORD, load(TestCertificateFactory.separateKeyPassword()))
    }

    @Test
    fun rejectsMalformedInput() = runTest {
        val result = load(byteArrayOf(1, 2, 3, 4))

        assertFailure(CertificateErrorCode.INVALID_PKCS12_FILE, result)
    }

    @Test
    fun inputReadFailureIsNotClassifiedAsPkcs12Encryption() = runTest {
        val input = object : InputStream() {
            override fun read(): Int = throw IOException(NoSuchAlgorithmException())
        }
        assertFailure(
            CertificateErrorCode.INVALID_PASSWORD_OR_FILE,
            Pkcs12Loader(clock = clock).load(input, null, TestCertificateFactory.password()),
        )
    }

    @Test
    fun rejectsDeclaredOversizeBeforeReading() = runTest {
        val result = Pkcs12Loader(clock = clock).load(
            input = ByteArrayInputStream(byteArrayOf(1)),
            declaredSize = Pkcs12Loader.MAX_INPUT_BYTES + 1L,
            password = TestCertificateFactory.password(),
        )

        assertFailure(CertificateErrorCode.FILE_TOO_LARGE, result)
    }

    @Test
    fun rejectsActualOversizeBeforeParsing() = runTest {
        val result = load(ByteArray(Pkcs12Loader.MAX_INPUT_BYTES + 1))

        assertFailure(CertificateErrorCode.FILE_TOO_LARGE, result)
    }

    @Test
    fun rejectsCertificateOnlyStore() = runTest {
        assertFailure(
            CertificateErrorCode.PRIVATE_KEY_MISSING,
            load(TestCertificateFactory.certificateOnly()),
        )
    }

    @Test
    fun acceptsP256P384AndP521EcIdentities() = runTest {
        for (curve in listOf("secp256r1", "secp384r1", "secp521r1")) {
            val result = load(TestCertificateFactory.ecIdentity(curve))
            assertTrue(curve, result is CertificateLoadResult.Success)
            val identity = (result as CertificateLoadResult.Success).identity
            assertEquals("EC", identity.certificate.publicKey.algorithm)
            assertEquals("Identidad EC", identity.summary.ownerName)
        }
    }

    @Test
    fun rejectsEcPrivateKeyOutsideTheAllowedCurves() = runTest {
        assertFailure(
            CertificateErrorCode.UNSUPPORTED_KEY_TYPE,
            load(TestCertificateFactory.ecIdentity("secp256k1")),
        )
    }

    @Test
    fun bundledProviderOnlyDiagnosesAnAuthenticatedUnsupportedKey() {
        val error = CertificateErrorCode.INVALID_PASSWORD_OR_FILE
        val password = TestCertificateFactory.password()
        val unsupported = TestCertificateFactory.ecIdentity("secp256k1")
        val allowed = listOf(TestCertificateFactory.validRsa()) +
            listOf("secp256r1", "secp384r1", "secp521r1").map(TestCertificateFactory::ecIdentity)
        try {
            assertTrue(provesUnsupportedKey(unsupported, password, error))
            allowed.forEach { assertTrue(!provesUnsupportedKey(it, password, error)) }
            val random = kotlin.random.Random(20261208)
            repeat(8) {
                val wrong = "incorrect-${random.nextInt()}".toCharArray()
                val corrupt = unsupported.copyOf().apply {
                    // Invalidate the DER envelope, not an unauthenticated provider message.
                    this[0] = 0
                }
                try {
                    assertTrue(!provesUnsupportedKey(unsupported, wrong, error))
                    assertTrue(!provesUnsupportedKey(corrupt, password, error))
                } finally {
                    wrong.fill('\u0000')
                    corrupt.fill(0)
                }
            }
        } finally {
            password.fill('\u0000')
            unsupported.fill(0)
            allowed.forEach { it.fill(0) }
        }
    }

    @Test
    fun multiAliasUnsupportedKeyDiagnosticDetectsUnsupportedEntry() {
        val password = TestCertificateFactory.password()
        val validRsa = TestCertificateFactory.validRsa()
        val unsupportedEc = TestCertificateFactory.ecIdentity("secp256k1")
        val multiValid = TestCertificateFactory.multiplePrivateEntries()
        val multiUnsupported = ByteArrayOutputStream().use { output ->
            val bc = BundledBouncyCastle.provider
            val store = KeyStore.getInstance("PKCS12", bc).apply { load(null, password) }
            val rsaStore = KeyStore.getInstance("PKCS12", bc).apply { load(ByteArrayInputStream(validRsa), password) }
            val ecStore = KeyStore.getInstance("PKCS12", bc).apply {
                load(ByteArrayInputStream(unsupportedEc), password)
            }
            val rsaAlias = rsaStore.aliases().toList().single { rsaStore.isKeyEntry(it) }
            val ecAlias = ecStore.aliases().toList().single { ecStore.isKeyEntry(it) }
            store.setKeyEntry(
                "rsa", rsaStore.getKey(rsaAlias, password), password, rsaStore.getCertificateChain(rsaAlias),
            )
            store.setKeyEntry(
                "ec", ecStore.getKey(ecAlias, password), password, ecStore.getCertificateChain(ecAlias),
            )
            store.store(output, password)
            output.toByteArray()
        }
        val separateKeyPassword = "other-key-password".toCharArray()
        val unreadableThenUnsupported = ByteArrayOutputStream().use { output ->
            val bc = BundledBouncyCastle.provider
            val store = KeyStore.getInstance("PKCS12", bc).apply { load(null, password) }
            val rsaStore = KeyStore.getInstance("PKCS12", bc).apply { load(ByteArrayInputStream(validRsa), password) }
            val ecStore = KeyStore.getInstance("PKCS12", bc).apply {
                load(ByteArrayInputStream(unsupportedEc), password)
            }
            val rsaAlias = rsaStore.aliases().toList().single { rsaStore.isKeyEntry(it) }
            val ecAlias = ecStore.aliases().toList().single { ecStore.isKeyEntry(it) }
            store.setKeyEntry(
                "0-locked-rsa",
                rsaStore.getKey(rsaAlias, password),
                separateKeyPassword,
                rsaStore.getCertificateChain(rsaAlias),
            )
            store.setKeyEntry(
                "1-unsupported-ec",
                ecStore.getKey(ecAlias, password),
                password,
                ecStore.getCertificateChain(ecAlias),
            )
            store.store(output, password)
            output.toByteArray()
        }
        try {
            val error = CertificateErrorCode.INVALID_PASSWORD_OR_FILE
            assertTrue(provesUnsupportedKey(multiUnsupported, password, error))
            assertTrue(provesUnsupportedKey(unreadableThenUnsupported, password, error))
            assertTrue(!provesUnsupportedKey(multiValid, password, error))
        } finally {
            password.fill('\u0000')
            separateKeyPassword.fill('\u0000')
            validRsa.fill(0)
            unsupportedEc.fill(0)
            multiValid.fill(0)
            multiUnsupported.fill(0)
            unreadableThenUnsupported.fill(0)
        }
    }

    @Test
    fun commonNameDecodesRfc2253HexEscapesAndDerHexValues() {
        assertEquals("José García", commonName(X500Principal("CN=Jos\\C3\\A9 Garc\\C3\\ADa,O=Prueba,C=ES")))
        assertEquals("José", commonName(X500Principal("CN=#0c054a6f73c3a9,O=Prueba,C=ES")))
        assertEquals("Test", commonName(X500Principal("CN=#130454657374,O=Prueba,C=ES")))
        assertEquals("López, Juan", commonName(X500Principal("CN=L\\C3\\B3pez\\, Juan,O=Prueba,C=ES")))
        assertEquals("O=Sin CN,C=ES", commonName(X500Principal("O=Sin CN,C=ES")))
    }

    @Test
    fun rejectsExpiredCertificate() = runTest {
        assertFailure(
            CertificateErrorCode.CERTIFICATE_EXPIRED,
            load(TestCertificateFactory.expired()),
        )
    }

    @Test
    fun rejectsNotYetValidCertificate() = runTest {
        assertFailure(
            CertificateErrorCode.CERTIFICATE_NOT_YET_VALID,
            load(TestCertificateFactory.notYetValid()),
        )
    }

    @Test
    fun rejectsCertificateWithoutDigitalSignatureUsage() = runTest {
        assertFailure(
            CertificateErrorCode.KEY_USAGE_NOT_PERMITTED,
            load(TestCertificateFactory.withoutDigitalSignatureUsage()),
        )
    }

    @Test
    fun importsContentCommitmentOnlyWithoutGrantingTlsUsage() = runTest {
        val result = load(TestCertificateFactory.nonRepudiationOnly()) as CertificateLoadResult.Success
        assertTrue(!result.identity.certificate.keyUsage[0])
        assertTrue(result.identity.certificate.keyUsage[1])
    }

    @Test
    fun rejectsMultiplePrivateKeyEntries() = runTest {
        assertFailure(
            CertificateErrorCode.MULTIPLE_PRIVATE_KEYS,
            load(TestCertificateFactory.multiplePrivateEntries()),
        )
    }

    @Test
    fun rejectsMoreThanThirtyTwoAliases() = runTest {
        assertFailure(
            CertificateErrorCode.TOO_MANY_ENTRIES,
            load(TestCertificateFactory.tooManyAliases()),
        )
    }

    @Test
    fun rejectsChainLongerThanSixteenCertificates() = runTest {
        assertFailure(
            CertificateErrorCode.CHAIN_TOO_LONG,
            load(TestCertificateFactory.oversizedChain()),
        )
    }

    @Test
    fun rejectsMismatchedPrivateKeyAndCertificate() = runTest {
        assertFailure(
            CertificateErrorCode.KEY_CERTIFICATE_MISMATCH,
            load(TestCertificateFactory.mismatchedKeyAndCertificate()),
        )
    }

    @Test
    fun resultModelHasNoArbitraryThrowableOrMessageField() {
        val forbiddenTypes = setOf(Throwable::class.java, String::class.java)
        val failureFields = CertificateLoadResult.Failure::class.java.declaredFields

        assertTrue(failureFields.none { it.type in forbiddenTypes })
    }

    @Test
    fun boundedClearingAccumulatorZeroesEverySupersededAndFinalBufferProperty() {
        val rng = kotlin.random.Random(0x5EED4702L)
        repeat(80) {
            val allocated = mutableListOf<ByteArray>()
            val maxBytes = rng.nextInt(64, 4096)
            val initialCap = rng.nextInt(4, 32)
            val accumulator = BoundedClearingAccumulator(
                maxBytes = maxBytes,
                initialCapacity = initialCap,
                allocate = { size -> ByteArray(size).also(allocated::add) },
            )
            val expected = mutableListOf<Byte>()
            val targetLen = rng.nextInt(0, maxBytes + 1)
            while (expected.size < targetLen) {
                val chunkLen = minOf(rng.nextInt(1, 48), targetLen - expected.size)
                val chunk = ByteArray(chunkLen) { rng.nextInt(1, 256).toByte() }
                accumulator.write(chunk, 0, chunkLen)
                chunk.forEach(expected::add)
                // Every previously superseded buffer must already be completely wiped.
                for (i in 0 until allocated.size - 1) {
                    assertTrue("Superseded buffer $i not zeroed", allocated[i].all { it == 0.toByte() })
                }
            }
            org.junit.Assert.assertArrayEquals(expected.toByteArray(), accumulator.toByteArray())
            if (targetLen == maxBytes) {
                org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                    accumulator.write(byteArrayOf(1), 0, 1)
                }
            }
            accumulator.clear()
            assertTrue("Final buffers not zeroed", allocated.all { buf -> buf.all { it == 0.toByte() } })
        }
    }

    private suspend fun load(
        bytes: ByteArray,
        password: CharArray = TestCertificateFactory.password(),
    ): CertificateLoadResult = Pkcs12Loader(clock = clock).load(
        input = ByteArrayInputStream(bytes),
        declaredSize = bytes.size.toLong(),
        password = password,
    )

    private fun assertFailure(
        expected: CertificateErrorCode,
        result: CertificateLoadResult,
    ) {
        assertEquals(expected, (result as CertificateLoadResult.Failure).code)
    }
}
