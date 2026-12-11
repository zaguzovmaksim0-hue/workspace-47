package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave30CertificateUnlockPersistenceTest {
    private val baseTime = Instant.parse("2026-12-11T10:00:00Z")
    private val reference = StoredCertificateReference(
        uri = Uri.parse("content://synthetic/fnmt-cert"),
        displayName = "fnmt.p12",
        mimeType = CertificateRepository.MIME_X_PKCS12,
        size = 4096,
        summary = null,
    )

    @Test
    fun androidKeystoreCacheAutoRestoresWithoutExplicitPrompt() {
        val cache = AndroidKeystoreCertificateUnlockCache(
            context = ApplicationProvider.getApplicationContext(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertFalse(cache.requiresExplicitRestore)
        assertFalse(cache.isAwaitingAuthentication)
    }

    @Test
    fun persistentUnlockSurvivesProcessRestartForAllTtlDurationsUntilExpiry() = runTest {
        val durations = listOf(
            Duration.ofMinutes(15),
            Duration.ofHours(1),
            Duration.ofHours(24),
        )
        for (ttl in durations) {
            val storage = InMemoryStorage()
            val keys = InMemoryKeys()
            var elapsedNanos = 1_000_000_000L
            val bootCount = 7

            val writer = createCache(storage, keys, { CertificateUnlockBootTime(bootCount, elapsedNanos) })
            val expiry = baseTime.plus(ttl)
            assertTrue(writer.store(reference, "secret-pass".toCharArray(), baseTime, expiry, elapsedNanos))

            // Simulate process kill & reopen well before TTL expiry.
            elapsedNanos += ttl.dividedBy(2).toNanos()
            val reopened = createCache(storage, keys, { CertificateUnlockBootTime(bootCount, elapsedNanos) })
            val restored = checkNotNull(reopened.restore(reference, baseTime.plus(ttl.dividedBy(2))))
            restored.use {
                assertArrayEquals("secret-pass".toCharArray(), it.password)
                assertEquals(expiry, it.expiresAt)
            }

            // Once TTL elapses, cache must refuse restore and wipe stored ciphertext.
            elapsedNanos += ttl.toNanos()
            val expired = createCache(storage, keys, { CertificateUnlockBootTime(bootCount, elapsedNanos) })
            assertNull(expired.restore(reference, expiry.plusSeconds(1)))
            assertNull(storage.bytes)
        }
    }

    @Test
    fun persistentUnlockWipesOnRebootAndManualClear() = runTest {
        val storage = InMemoryStorage()
        val keys = InMemoryKeys()
        var bootCount = 3
        val elapsedNanos = 5_000_000_000L
        val expiry = baseTime.plus(Duration.ofHours(1))

        val writer = createCache(storage, keys, { CertificateUnlockBootTime(bootCount, elapsedNanos) })
        assertTrue(writer.store(reference, "secret-pass".toCharArray(), baseTime, expiry, elapsedNanos))

        // Reboot increments BOOT_COUNT -> must wipe and return null.
        bootCount = 4
        val afterReboot = createCache(storage, keys, { CertificateUnlockBootTime(bootCount, 1_000_000L) })
        assertNull(afterReboot.restore(reference, baseTime.plus(Duration.ofMinutes(5))))
        assertNull(storage.bytes)

        // Manual clear() / forget() must wipe stored record and revoke key.
        assertTrue(afterReboot.store(reference, "secret-pass".toCharArray(), baseTime, expiry, 1_000_000L))
        assertTrue(afterReboot.clearAndReport())
        assertNull(storage.bytes)
        assertNull(afterReboot.restore(reference, baseTime.plus(Duration.ofMinutes(1))))
    }

    private fun createCache(
        storage: InMemoryStorage,
        keys: InMemoryKeys,
        bootTimeSource: () -> CertificateUnlockBootTime,
    ): EncryptedCertificateUnlockCache = EncryptedCertificateUnlockCache(
        storage = storage,
        keyProvider = keys,
        bootTimeSource = bootTimeSource,
        sessionMonotonicNanos = { bootTimeSource().elapsedRealtimeNanos },
        ioDispatcher = Dispatchers.Unconfined,
        persistentCacheAllowed = true,
    )

    private class InMemoryKeys : CertificateUnlockKeyProvider {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun getOrCreate(): SecretKey = key
        override fun getExisting(): SecretKey = key
        override fun revoke(): Boolean = true
    }

    private class InMemoryStorage : CertificateUnlockRecordStorage {
        var bytes: ByteArray? = null
        override fun read(): ByteArray? = bytes?.copyOf()
        override fun write(record: ByteArray): Boolean {
            bytes = record.copyOf()
            return true
        }
        override fun clear(): Boolean {
            bytes?.fill(0)
            bytes = null
            return true
        }
    }
}
