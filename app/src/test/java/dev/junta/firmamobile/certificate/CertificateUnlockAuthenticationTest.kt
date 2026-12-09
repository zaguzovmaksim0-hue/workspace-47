package dev.junta.firmamobile.certificate

import android.net.Uri
import java.time.Duration
import kotlin.random.Random
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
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
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CertificateUnlockAuthenticationTest {
    private val now = Instant.parse("2026-10-18T09:00:00Z")
    private val expiry = now.plus(Duration.ofMinutes(15))
    private val reference = StoredCertificateReference(Uri.parse("content://synthetic/auth"), "synthetic.p12",
        CertificateRepository.MIME_X_PKCS12, 4096, null)
    private class Storage : CertificateUnlockRecordStorage {
        var bytes: ByteArray? = null
        var writes = 0
        override fun read() = bytes?.copyOf()
        override fun write(record: ByteArray): Boolean { writes++; bytes = record.copyOf(); return true }
        override fun clear(): Boolean { bytes = null; return true }
    }
    private class Keys : TypedCertificateUnlockKeyProvider {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var authorize: suspend (Cipher) -> Boolean = { true }
        var prompts = 0
        var nextOutcome: CertificateUnlockOutcome? = null
        override fun getOrCreate() = key
        override suspend fun authenticateCipher(cipher: Cipher): Boolean { prompts++; return authorize(cipher) }

        override suspend fun authenticateCipherOutcome(cipher: Cipher): CertificateUnlockOutcome {
            val outcome = nextOutcome
            if (outcome != null) {
                prompts++
                return outcome
            }
            return if (authenticateCipher(cipher)) CertificateUnlockOutcome.Authenticated
            else CertificateUnlockOutcome.UnexpectedFailure
        }
    }
    private fun cache(storage: Storage, keys: Keys, dispatcher: kotlinx.coroutines.CoroutineDispatcher) =
        EncryptedCertificateUnlockCache(storage, keys, { CertificateUnlockBootTime(1, 1L) }, { 1L }, dispatcher)

    @Test fun deniedEncryptionCannotWriteAPasswordRecord() = runTest {
        val storage = Storage(); val keys = Keys().apply { authorize = { false } }
        assertFalse(cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
            .store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        assertEquals(1, keys.prompts); assertEquals(0, storage.writes); assertNull(storage.bytes)
    }
    @Test fun deniedDecryptionReturnsNoPasswordAndMayBeRetried() = runTest {
        val storage = Storage(); val keys = Keys()
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        assertTrue(cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        keys.authorize = { false }
        assertNull(cache.restore(reference, now)); assertNotNull(storage.bytes)
        keys.authorize = { true }
        checkNotNull(cache.restore(reference, now)).use { assertArrayEquals("synthetic".toCharArray(), it.password) }
        assertEquals(3, keys.prompts)
    }
    @Test fun revocationDuringEncryptionApprovalCannotResurrectRecord() = runTest {
        val storage = Storage(); val keys = Keys(); val approval = CompletableDeferred<Boolean>()
        keys.authorize = { approval.await() }
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val result = async { cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L) }
        runCurrent(); assertEquals(1, keys.prompts)
        cache.clear(); approval.complete(true)
        assertFalse(result.await()); assertNull(storage.bytes); assertEquals(0, storage.writes)
    }
    @Test fun revocationDuringDecryptionApprovalCannotReturnPassword() = runTest {
        val storage = Storage(); val keys = Keys()
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        assertTrue(cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        val approval = CompletableDeferred<Boolean>(); keys.authorize = { approval.await() }
        val result = async { cache.restore(reference, now) }
        runCurrent(); cache.clear(); approval.complete(true)
        assertNull(result.await()); assertNull(storage.bytes)
    }
    @Test fun cancellationDuringApprovalCannotCommitPassword() = runTest {
        val storage = Storage(); val keys = Keys(); val approval = CompletableDeferred<Boolean>()
        keys.authorize = { approval.await() }
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val result = async { cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L) }
        runCurrent(); result.cancel(); result.join(); approval.complete(true); runCurrent()
        assertTrue(result.isCancelled); assertNull(storage.bytes); assertEquals(0, storage.writes)
    }
    @Test fun expiredRecordIsRejectedBeforePrompt() = runTest {
        val storage = Storage(); val keys = Keys()
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        assertTrue(cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        assertNull(cache.restore(reference, expiry)); assertEquals(1, keys.prompts)
    }

    @Test
    fun typedRestoreFailureIsPerAttemptAndTransientFailuresAllowRetry() = runTest {
        val storage = Storage()
        val keys = Keys()
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        assertEquals(
            CertificateRestoreResult.Unavailable(CertificateRestoreFailure.ExpiredOrMissing),
            cache.restoreResult(reference, now),
        )
        assertTrue(cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        val transient = mapOf(
            CertificateUnlockOutcome.UserCancelled to CertificateRestoreFailure.UserCancelled,
            CertificateUnlockOutcome.BiometricLockout to CertificateRestoreFailure.TemporarilyUnavailable,
            CertificateUnlockOutcome.TemporarilyUnavailable to CertificateRestoreFailure.TemporarilyUnavailable,
            CertificateUnlockOutcome.HardwareUnavailable to CertificateRestoreFailure.TemporarilyUnavailable,
            CertificateUnlockOutcome.BiometricNotEnrolled to CertificateRestoreFailure.ReauthenticationRequired,
            CertificateUnlockOutcome.UnexpectedFailure to CertificateRestoreFailure.GenericFailure,
        )
        val random = Random(160101)
        repeat(48) {
            val (outcome, reason) = transient.entries.random(random)
            keys.nextOutcome = outcome
            assertEquals(CertificateRestoreResult.Unavailable(reason), cache.restoreResult(reference, now))
            assertNotNull(storage.bytes)
        }
        keys.nextOutcome = CertificateUnlockOutcome.Authenticated
        val restored = cache.restoreResult(reference, now) as CertificateRestoreResult.Restored
        restored.unlock.use { assertArrayEquals("synthetic".toCharArray(), it.password) }
        keys.nextOutcome = CertificateUnlockOutcome.KeyInvalidated
        assertEquals(
            CertificateRestoreResult.Unavailable(CertificateRestoreFailure.ReauthenticationRequired),
            cache.restoreResult(reference, now),
        )
        assertNull(storage.bytes)
    }

    @Test
    fun typedExpiryNeverInvokesAuthentication() = runTest {
        val storage = Storage()
        val keys = Keys()
        val cache = cache(storage, keys, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        assertTrue(cache.store(reference, "synthetic".toCharArray(), now, expiry, 1L))
        assertEquals(
            CertificateRestoreResult.Unavailable(CertificateRestoreFailure.ExpiredOrMissing),
            cache.restoreResult(reference, expiry),
        )
        assertEquals(1, keys.prompts)
    }
}
