package dev.junta.firmamobile.certificate

import android.net.Uri
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.time.Duration
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class CertificateUnlockCacheHardeningTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val now = Instant.parse("2026-12-10T10:00:00Z")
    private val expiry = now.plus(Duration.ofHours(1))
    private val reference = StoredCertificateReference(
        uri = Uri.parse("content://documents/hardening"),
        displayName = "hardening.p12",
        mimeType = CertificateRepository.MIME_X_PKCS12,
        size = 4096,
        summary = null,
    )

    @Test
    fun storeRecoversFromKeyPermanentlyInvalidatedByRevokingClearingAndRegenerating() = runTest {
        val storage = RecordingStorage().apply { bytes = byteArrayOf(9, 8, 7) }
        val keys = HardeningKeyProvider(initialKey = invalidatedKey())
        val cache = cache(storage, keys)

        assertTrue(cache.store(reference, "recovered-pw".toCharArray(), now, expiry, BOOT_NANOS))
        assertEquals(1, keys.revokeCalls)
        assertEquals(2, keys.createCalls)
        assertTrue(storage.clearCalls >= 1)

        val restored = checkNotNull(cache.restore(reference, now.plusSeconds(1)))
        restored.use { assertArrayEquals("recovered-pw".toCharArray(), it.password) }
    }

    @Test
    fun storeFailsClosedWhenInvalidatedKeyCannotBeRevokedOrRemainsInvalidated() = runTest {
        val unrevocableStorage = RecordingStorage().apply { bytes = byteArrayOf(1, 2, 3) }
        val unrevocableKeys = HardeningKeyProvider(
            initialKey = invalidatedKey(),
            revokeResult = false,
        )
        val unrevocableCache = cache(unrevocableStorage, unrevocableKeys)

        assertFalse(unrevocableCache.store(reference, "pw".toCharArray(), now, expiry, BOOT_NANOS))
        assertNull(unrevocableStorage.bytes)
        assertEquals(1, unrevocableKeys.createCalls)

        val brokenStorage = RecordingStorage().apply { bytes = byteArrayOf(4, 5, 6) }
        val brokenKeys = HardeningKeyProvider(
            initialKey = invalidatedKey(),
            alwaysGenerateInvalidated = true,
        )
        val brokenCache = cache(brokenStorage, brokenKeys)

        assertFalse(brokenCache.store(reference, "pw".toCharArray(), now, expiry, BOOT_NANOS))
        assertNull(brokenStorage.bytes)
        assertEquals(2, brokenKeys.createCalls)
    }

    @Test
    fun decryptKeyPermanentlyInvalidatedRevokesKeyClearsOrphanAndRequestsReauth() = runTest {
        val storage = RecordingStorage()
        val keys = HardeningKeyProvider()
        val cache = cache(storage, keys)

        assertTrue(cache.store(reference, "before-enroll".toCharArray(), now, expiry, BOOT_NANOS))
        keys.currentKey = invalidatedKey()

        assertEquals(
            CertificateRestoreResult.Unavailable(CertificateRestoreFailure.ReauthenticationRequired),
            cache.restoreResult(reference, now.plusSeconds(1)),
        )
        assertEquals(1, keys.revokeCalls)
        assertNull(storage.bytes)
        assertTrue(storage.clearCalls >= 1)

        assertTrue(cache.store(reference, "after-enroll".toCharArray(), now, expiry, BOOT_NANOS))
        checkNotNull(cache.restore(reference, now.plusSeconds(1))).use {
            assertArrayEquals("after-enroll".toCharArray(), it.password)
        }
    }

    @Test
    fun cancelledAuthenticateCipherDuringOverwriteClearsPriorUnlockRecord() = runTest {
        val storage = RecordingStorage()
        val keys = HardeningKeyProvider()
        val cache = cache(storage, keys)

        assertTrue(cache.store(reference, "old-secret".toCharArray(), now, expiry, BOOT_NANOS))
        assertTrue(storage.bytes != null)

        keys.authorize = { false }
        assertFalse(cache.store(reference, "new-secret".toCharArray(), now, expiry, BOOT_NANOS))
        assertNull(storage.bytes)
        assertTrue(keys.revokeCalls >= 1)
        assertNull(cache.restore(reference, now.plusSeconds(1)))
    }

    @Test
    fun staleCancelledAuthenticateCipherDoesNotClearNewerCommittedUnlockRecord() = runTest {
        val storage = RecordingStorage()
        val keys = HardeningKeyProvider()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = cache(storage, keys, dispatcher)

        assertTrue(cache.store(reference, "initial-secret".toCharArray(), now, expiry, BOOT_NANOS))

        val staleApproval = CompletableDeferred<Boolean>()
        keys.authorize = {
            keys.authorize = { true }
            staleApproval.await()
        }
        val staleStore = async {
            cache.store(reference, "cancelled-secret".toCharArray(), now, expiry, BOOT_NANOS)
        }
        runCurrent()

        assertTrue(cache.store(reference, "newer-secret".toCharArray(), now, expiry, BOOT_NANOS))
        staleApproval.complete(false)
        assertFalse(staleStore.await())

        checkNotNull(cache.restore(reference, now.plusSeconds(1))).use {
            assertArrayEquals("newer-secret".toCharArray(), it.password)
        }
    }

    @Test
    fun coroutineCancellationDuringOverwriteClearsPriorUnlockRecordAndRethrows() = runTest {
        val storage = RecordingStorage()
        val keys = HardeningKeyProvider()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = cache(storage, keys, dispatcher)

        assertTrue(cache.store(reference, "old-secret".toCharArray(), now, expiry, BOOT_NANOS))
        assertTrue(storage.bytes != null)

        val approval = CompletableDeferred<Boolean>()
        keys.authorize = { approval.await() }
        val overwrite = async {
            cache.store(reference, "new-secret".toCharArray(), now, expiry, BOOT_NANOS)
        }
        runCurrent()

        overwrite.cancel()
        overwrite.join()
        assertTrue(overwrite.isCancelled)
        assertNull(storage.bytes)
        assertTrue(keys.revokeCalls >= 1)
        assertNull(cache.restore(reference, now.plusSeconds(1)))
    }

    @Test
    fun staleCoroutineCancellationDoesNotClearNewerCommittedUnlockRecord() = runTest {
        val storage = RecordingStorage()
        val keys = HardeningKeyProvider()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = cache(storage, keys, dispatcher)

        assertTrue(cache.store(reference, "initial-secret".toCharArray(), now, expiry, BOOT_NANOS))

        val staleApproval = CompletableDeferred<Boolean>()
        keys.authorize = {
            keys.authorize = { true }
            staleApproval.await()
        }
        val staleStore = async {
            cache.store(reference, "cancelled-secret".toCharArray(), now, expiry, BOOT_NANOS)
        }
        runCurrent()

        assertTrue(cache.store(reference, "newer-secret".toCharArray(), now, expiry, BOOT_NANOS))
        staleStore.cancel()
        staleStore.join()
        assertTrue(staleStore.isCancelled)

        checkNotNull(cache.restore(reference, now.plusSeconds(1))).use {
            assertArrayEquals("newer-secret".toCharArray(), it.password)
        }
    }

    @Test
    fun missingKeystoreKeyDuringRestoreDeletesOrphanedFileAndAllowsFreshStore() = runTest {
        val file = temporaryFolder.newFolder("no-backup").resolve("certificate_unlock_v2.bin")
        val storage = AtomicCertificateUnlockRecordStorage(file)
        val keys = HardeningKeyProvider()
        val cache = cache(storage, keys)

        assertTrue(cache.store(reference, "orphaned-secret".toCharArray(), now, expiry, BOOT_NANOS))
        assertTrue(file.isFile)
        assertEquals(1, keys.createCalls)

        keys.currentKey = null
        assertEquals(
            CertificateRestoreResult.Unavailable(CertificateRestoreFailure.ReauthenticationRequired),
            cache.restoreResult(reference, now.plusSeconds(1)),
        )
        assertFalse(file.exists())
        assertEquals(1, keys.createCalls)

        assertTrue(cache.store(reference, "fresh-secret".toCharArray(), now, expiry, BOOT_NANOS))
        assertEquals(2, keys.createCalls)
        checkNotNull(cache.restore(reference, now.plusSeconds(1))).use {
            assertArrayEquals("fresh-secret".toCharArray(), it.password)
        }
    }

    private fun cache(
        storage: CertificateUnlockRecordStorage,
        keys: CertificateUnlockKeyProvider,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): EncryptedCertificateUnlockCache = EncryptedCertificateUnlockCache(
        storage = storage,
        keyProvider = keys,
        bootTimeSource = { CertificateUnlockBootTime(bootCount = 1, elapsedRealtimeNanos = BOOT_NANOS) },
        sessionMonotonicNanos = { SESSION_NANOS },
        ioDispatcher = ioDispatcher,
    )

    private fun invalidatedKey(): SecretKey = object : SecretKey {
        override fun getAlgorithm(): String = "AES"
        override fun getFormat(): String = "RAW"
        override fun getEncoded(): ByteArray = throw KeyPermanentlyInvalidatedException()
    }

    private class RecordingStorage : CertificateUnlockRecordStorage {
        var bytes: ByteArray? = null
        var clearCalls: Int = 0

        override fun read(): ByteArray? = bytes?.copyOf()

        override fun write(record: ByteArray): Boolean {
            bytes = record.copyOf()
            return true
        }

        override fun clear(): Boolean {
            clearCalls += 1
            bytes?.fill(0)
            bytes = null
            return true
        }
    }

    private class HardeningKeyProvider(
        initialKey: SecretKey? = null,
        private val revokeResult: Boolean = true,
        private val alwaysGenerateInvalidated: Boolean = false,
    ) : CertificateUnlockKeyProvider {
        var currentKey: SecretKey? = initialKey
        var createCalls: Int = if (initialKey != null) 1 else 0
        var revokeCalls: Int = 0
        var authorize: suspend (Cipher) -> Boolean = { true }

        override fun getOrCreate(): SecretKey = currentKey ?: nextKey().also {
            currentKey = it
            createCalls += 1
        }

        override fun getExisting(): SecretKey? = currentKey

        override suspend fun authenticateCipher(cipher: Cipher): Boolean = authorize(cipher)

        override fun revoke(): Boolean {
            revokeCalls += 1
            if (revokeResult) currentKey = null
            return revokeResult
        }

        private fun nextKey(): SecretKey = if (alwaysGenerateInvalidated) {
            object : SecretKey {
                override fun getAlgorithm(): String = "AES"
                override fun getFormat(): String = "RAW"
                override fun getEncoded(): ByteArray = throw KeyPermanentlyInvalidatedException()
            }
        } else {
            KeyGenerator.getInstance("AES").apply { init(AES_KEY_BITS) }.generateKey()
        }
    }

    private companion object {
        const val BOOT_NANOS = 1_000_000_000L
        const val SESSION_NANOS = 10_000_000_000L
        const val AES_KEY_BITS = 256
    }
}
