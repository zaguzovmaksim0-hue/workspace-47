package dev.junta.firmamobile.certificate

import android.net.Uri
import java.time.Duration
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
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
class CertificateUnlockCacheCommitExpiryTest {
    private val now = Instant.parse("2030-01-01T00:00:00Z")
    private val reference = StoredCertificateReference(
        uri = Uri.parse("content://documents/identity"),
        displayName = "identity.p12",
        mimeType = CertificateRepository.MIME_X_PKCS12,
        size = 4096,
        summary = null,
    )

    @Test
    fun storeFailsClosedWhenLeaseExpiresDuringAuthentication() = runTest {
        val storage = InMemoryStorage()
        var bootTime: CertificateUnlockBootTime? = CertificateUnlockBootTime(
            bootCount = 4,
            elapsedRealtimeNanos = 1_000L,
        )
        val retention = Duration.ofSeconds(10)
        val cache = EncryptedCertificateUnlockCache(
            storage = storage,
            keyProvider = HookedKeyProvider {
                bootTime = CertificateUnlockBootTime(bootCount = 4, elapsedRealtimeNanos = 1_000L + retention.toNanos())
            },
            bootTimeSource = { bootTime },
            sessionMonotonicNanos = { 50_000L },
        )

        val stored = cache.store(reference, "secret".toCharArray(), now, now.plus(retention), 1_000L)

        assertFalse(stored)
        assertNull(storage.bytes)
        assertNull(cache.restore(reference, now.plusSeconds(1)))
    }

    @Test
    fun storeSucceedsAtOneNanoBeforeBoundaryWithoutExtendingOriginalLease() = runTest {
        val storage = InMemoryStorage()
        val retention = Duration.ofSeconds(10)
        var bootNanos = 1_000L
        var sessionNanos = 50_000L
        val cache = EncryptedCertificateUnlockCache(
            storage = storage,
            keyProvider = HookedKeyProvider { bootNanos = 1_000L + retention.toNanos() - 1L },
            bootTimeSource = { CertificateUnlockBootTime(bootCount = 4, elapsedRealtimeNanos = bootNanos) },
            sessionMonotonicNanos = { sessionNanos },
        )

        assertTrue(cache.store(reference, "secret".toCharArray(), now, now.plus(retention), 1_000L))
        val restored = checkNotNull(cache.restore(reference, now.plusSeconds(9)))
        restored.use { unlock ->
            assertArrayEquals("secret".toCharArray(), unlock.password)
            assertFalse(unlock.lease.isExpiredOrInvalid(sessionNanos))
            sessionNanos += 1L
            assertTrue(unlock.lease.isExpiredOrInvalid(sessionNanos))
        }
    }

    @Test
    fun storeFailsClosedWhenBootIdentityChangesRewindsOrDisappearsBeforeCommit() = runTest {
        val retention = Duration.ofSeconds(10)
        val mutations: List<() -> CertificateUnlockBootTime?> = listOf(
            { CertificateUnlockBootTime(bootCount = 5, elapsedRealtimeNanos = 2_000L) },
            { CertificateUnlockBootTime(bootCount = 4, elapsedRealtimeNanos = 1_500L) },
            { null },
        )
        mutations.forEach { mutatedBoot ->
            val storage = InMemoryStorage()
            var bootTime: CertificateUnlockBootTime? = CertificateUnlockBootTime(
                bootCount = 4,
                elapsedRealtimeNanos = 2_000L,
            )
            val cache = EncryptedCertificateUnlockCache(
                storage = storage,
                keyProvider = HookedKeyProvider { bootTime = mutatedBoot() },
                bootTimeSource = { bootTime },
                sessionMonotonicNanos = { 50_000L },
            )

            assertFalse(cache.store(reference, "secret".toCharArray(), now, now.plus(retention), 1_000L))
            assertNull(storage.bytes)
        }
    }

    private class HookedKeyProvider(
        private val onAuthenticate: () -> Unit,
    ) : CertificateUnlockKeyProvider {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun getOrCreate(): SecretKey = key
        override suspend fun authenticateCipher(cipher: Cipher): Boolean {
            onAuthenticate()
            return true
        }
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
