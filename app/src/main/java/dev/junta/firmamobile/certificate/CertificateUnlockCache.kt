package dev.junta.firmamobile.certificate

import java.io.Closeable
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class CachedCertificateUnlock internal constructor(
    val password: CharArray,
    val expiresAt: Instant,
    internal val lease: CertificateUnlockLease,
) : Closeable {
    @Synchronized
    override fun close() {
        password.fill('\u0000')
    }
}

enum class CertificateRestoreFailure {
    UserCancelled,
    TemporarilyUnavailable,
    ExpiredOrMissing,
    ReauthenticationRequired,
    GenericFailure,
}

sealed interface CertificateRestoreResult {
    data class Restored(val unlock: CachedCertificateUnlock) : CertificateRestoreResult
    data class Unavailable(val reason: CertificateRestoreFailure) : CertificateRestoreResult
}

private typealias RestoreFailure = CertificateRestoreFailure

private fun unavailable(reason: CertificateRestoreFailure): CertificateRestoreResult =
    CertificateRestoreResult.Unavailable(reason)

internal fun CertificateUnlockOutcome.restoreFailure(): CertificateRestoreFailure = when (this) {
    CertificateUnlockOutcome.UserCancelled -> RestoreFailure.UserCancelled
    CertificateUnlockOutcome.BiometricLockout,
    CertificateUnlockOutcome.HardwareUnavailable,
    CertificateUnlockOutcome.TemporarilyUnavailable,
    -> RestoreFailure.TemporarilyUnavailable
    CertificateUnlockOutcome.BiometricNotEnrolled,
    CertificateUnlockOutcome.KeyInvalidated,
    -> RestoreFailure.ReauthenticationRequired
    CertificateUnlockOutcome.Authenticated,
    CertificateUnlockOutcome.UnexpectedFailure,
    -> RestoreFailure.GenericFailure
}

interface CertificateUnlockCache {
    val requiresExplicitRestore: Boolean get() = false
    val isAwaitingAuthentication: Boolean get() = false

    suspend fun store(
        reference: StoredCertificateReference,
        password: CharArray,
        issuedAt: Instant,
        expiresAt: Instant,
        observedAtMonotonicNanos: Long,
    ): Boolean

    suspend fun restore(
        reference: StoredCertificateReference,
        now: Instant,
    ): CachedCertificateUnlock?

    suspend fun restoreResult(
        reference: StoredCertificateReference,
        now: Instant,
    ): CertificateRestoreResult = restore(reference, now)?.let { CertificateRestoreResult.Restored(it) }
        ?: CertificateRestoreResult.Unavailable(RestoreFailure.ExpiredOrMissing)

    /** Immediate in-process denial, without keystore/disk I/O. */
    fun invalidate() = Unit

    fun clear()

    /** False means durable revocation could not be verified. */
    fun clearAndReport(): Boolean { clear(); return true }
}

object NoOpCertificateUnlockCache : CertificateUnlockCache {
    override suspend fun store(
        reference: StoredCertificateReference,
        password: CharArray,
        issuedAt: Instant,
        expiresAt: Instant,
        observedAtMonotonicNanos: Long,
    ): Boolean = false

    override suspend fun restore(
        reference: StoredCertificateReference,
        now: Instant,
    ): CachedCertificateUnlock? = null

    override fun clear() = Unit
}

interface CertificateUnlockRecordStorage {
    fun read(): ByteArray?

    fun write(record: ByteArray): Boolean

    fun clear(): Boolean
}

fun interface CertificateUnlockKeyProvider {
    fun getOrCreate(): SecretKey
    fun getExisting(): SecretKey? = getOrCreate()
    suspend fun authenticateCipher(cipher: Cipher): Boolean = true
    /** Production providers revoke even when a record cannot be removed. */
    fun revoke(): Boolean = false
}

internal interface TypedCertificateUnlockKeyProvider : CertificateUnlockKeyProvider {
    suspend fun authenticateCipherOutcome(cipher: Cipher): CertificateUnlockOutcome
}

internal data class CertificateUnlockBootTime(
    val bootCount: Int,
    val elapsedRealtimeNanos: Long,
) {
    init {
        require(bootCount >= 0)
        require(elapsedRealtimeNanos >= 0L)
    }
}

internal fun interface CertificateUnlockBootTimeSource {
    fun read(): CertificateUnlockBootTime?
}

// Per-operation strong biometric OR device credential crypto is supported from API 30.
internal fun supportsPersistentCertificateUnlock(sdkInt: Int): Boolean =
    sdkInt >= android.os.Build.VERSION_CODES.R

class EncryptedCertificateUnlockCache internal constructor(
    private val storage: CertificateUnlockRecordStorage,
    private val keyProvider: CertificateUnlockKeyProvider,
    private val bootTimeSource: CertificateUnlockBootTimeSource,
    private val sessionMonotonicNanos: () -> Long,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val persistentCacheAllowed: Boolean = true,
) : CertificateUnlockCache {
    private val invalidationGeneration = AtomicLong(0)
    private val stateLock = Any()
    // Serializes durable key creation/write with revocation. A clear is not
    // acknowledged until an older commit can no longer resurrect its record.
    private val persistenceLock = Any()
    private var restoreBlocked = false
    private var clearsInProgress = 0

    override suspend fun store(
        reference: StoredCertificateReference,
        password: CharArray,
        issuedAt: Instant,
        expiresAt: Instant,
        observedAtMonotonicNanos: Long,
    ): Boolean {
        return if (!persistentCacheAllowed) {
            withContext(ioDispatcher) { clearAndReport() }
            false
        } else {
            val storeGeneration = synchronized(stateLock) {
                if (clearsInProgress != 0) return false
                invalidationGeneration.get()
            }
            withContext(ioDispatcher) {
                storeOnIo(
                    reference,
                    password,
                    issuedAt,
                    expiresAt,
                    observedAtMonotonicNanos,
                    storeGeneration,
                )
            }
        }
    }

    override suspend fun restore(
        reference: StoredCertificateReference,
        now: Instant,
    ): CachedCertificateUnlock? = restoreObserved(reference, now) {}

    override suspend fun restoreResult(
        reference: StoredCertificateReference,
        now: Instant,
    ): CertificateRestoreResult = restoreResultObserved(reference, now) {}

    internal suspend fun restoreObserved(
        reference: StoredCertificateReference,
        now: Instant,
        onAllocated: (CachedCertificateUnlock) -> Unit,
    ): CachedCertificateUnlock? =
        (restoreResultObserved(reference, now, onAllocated) as? CertificateRestoreResult.Restored)?.unlock

    private suspend fun restoreResultObserved(
        reference: StoredCertificateReference,
        now: Instant,
        onAllocated: (CachedCertificateUnlock) -> Unit,
    ): CertificateRestoreResult {
        return if (!persistentCacheAllowed) {
            withContext(ioDispatcher) { clearAndReport() }
            unavailable(RestoreFailure.TemporarilyUnavailable)
        } else {
            val generation = synchronized(stateLock) {
                if (restoreBlocked || clearsInProgress != 0) return unavailable(RestoreFailure.ExpiredOrMissing)
                invalidationGeneration.get()
            }
            RestoreAttempt(generation).restoreObserved(reference, now, onAllocated)
        }
    }

    override fun invalidate() {
        synchronized(stateLock) {
            invalidationGeneration.incrementAndGet()
            restoreBlocked = true
        }
    }

    override fun clear() { clearAndReport() }

    override fun clearAndReport(): Boolean = clearIfCurrent(null)

    // A delayed read/write failure must not revoke a newer, independently committed unlock.
    private fun clearIfCurrent(expectedGeneration: Long?): Boolean {
        synchronized(stateLock) {
            if (expectedGeneration != null && invalidationGeneration.get() != expectedGeneration) return false
            invalidationGeneration.incrementAndGet()
            restoreBlocked = true
            clearsInProgress++
        }
        return try {
            synchronized(persistenceLock) {
                val revoked = runCatching { keyProvider.revoke() }.getOrDefault(false)
                val removed = runCatching { storage.clear() }.getOrDefault(false)
                revoked || removed
            }
        } finally {
            synchronized(stateLock) { clearsInProgress-- }
        }
    }

    private suspend fun storeOnIo(
        reference: StoredCertificateReference,
        password: CharArray,
        issuedAt: Instant,
        expiresAt: Instant,
        observedAtMonotonicNanos: Long,
        storeGeneration: Long,
    ): Boolean {
        if (!validRetention(issuedAt, expiresAt) || observedAtMonotonicNanos < 0L ||
            password.isEmpty() || password.size > MAX_PASSWORD_CHARS
        ) {
            clearIfCurrent(storeGeneration)
            return false
        }
        var plainBytes: ByteArray? = null
        var referenceDigest: ByteArray? = null
        var authenticatedHeader: ByteArray? = null
        var cipherText: ByteArray? = null
        var record: ByteArray? = null
        return try {
            val currentBootTime = bootTimeSource.read() ?: run {
                clearIfCurrent(storeGeneration)
                return false
            }
            if (currentBootTime.elapsedRealtimeNanos < observedAtMonotonicNanos) {
                clearIfCurrent(storeGeneration)
                return false
            }
            val retentionNanos = Duration.between(issuedAt, expiresAt).toNanos()
            val ageAtStoreNanos = currentBootTime.elapsedRealtimeNanos - observedAtMonotonicNanos
            if (ageAtStoreNanos >= retentionNanos) {
                clearIfCurrent(storeGeneration)
                return false
            }
            val bootTime = currentBootTime.copy(
                elapsedRealtimeNanos = observedAtMonotonicNanos,
            )
            plainBytes = password.toUtf8Bytes()
            if (plainBytes.isEmpty() || plainBytes.size > MAX_PASSWORD_BYTES) {
                clearIfCurrent(storeGeneration)
                return false
            }
            referenceDigest = reference.digest()
            authenticatedHeader = createAuthenticatedHeader(
                issuedAt = issuedAt,
                expiresAt = expiresAt,
                bootTime = bootTime,
                referenceDigest = referenceDigest,
            )
            val cipher = synchronized(persistenceLock) {
                initEncryptCipher(keyProvider, storage) { invalidationGeneration.get() == storeGeneration }
            } ?: return false
            if (!keyProvider.authenticateCipher(cipher)) {
                clearIfCurrent(storeGeneration)
                return false
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            synchronized(persistenceLock) {
                if (invalidationGeneration.get() != storeGeneration) return false
                val iv = cipher.iv
                require(iv.size == GCM_IV_BYTES)
                cipher.updateAAD(authenticatedHeader)
                cipherText = cipher.doFinal(plainBytes)
                require(cipherText.size in MIN_CIPHERTEXT_BYTES..MAX_CIPHERTEXT_BYTES)
                record = createRecord(authenticatedHeader, iv, cipherText)
                if (!isCommitLeaseValid(
                        initialBootTime = currentBootTime,
                        commitBootTime = bootTimeSource.read(),
                        observedAtMonotonicNanos = observedAtMonotonicNanos,
                        retentionNanos = retentionNanos,
                    )
                ) {
                    clearIfCurrent(storeGeneration)
                    return false
                }
                val published = storage.write(record) && synchronized(stateLock) {
                    if (invalidationGeneration.get() != storeGeneration || clearsInProgress != 0) false
                    else {
                        // Supersede pending readers before the new password can be handed out.
                        invalidationGeneration.incrementAndGet()
                        restoreBlocked = false
                        true
                    }
                }
                // Still holding persistenceLock: this write did not publish a usable durable record.
                if (!published) clear()
                published
            }
        } catch (cancellation: CancellationException) {
            clearIfCurrent(storeGeneration)
            throw cancellation
        } catch (_: Exception) {
            clearIfCurrent(storeGeneration)
            false
        } finally {
            plainBytes?.fill(0)
            referenceDigest?.fill(0)
            authenticatedHeader?.fill(0)
            cipherText?.fill(0)
            record?.fill(0)
        }
    }

    // Ownership is linearized with invalidation; denied handoffs always wipe their allocation.
    private inner class RestoreHandoff(private val generation: Long) : Closeable {
        private val restored = AtomicReference<CachedCertificateUnlock?>(null)

        fun capture(result: CertificateRestoreResult, onAllocated: (CachedCertificateUnlock) -> Unit) {
            if (result is CertificateRestoreResult.Restored) {
                restored.set(result.unlock)
                onAllocated(result.unlock)
            }
        }

        fun claim(): CachedCertificateUnlock? = synchronized(stateLock) {
            val current = restored.get() ?: return@synchronized null
            if (restoreBlocked || invalidationGeneration.get() != generation) return@synchronized null
            val now = try {
                sessionMonotonicNanos()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return@synchronized null
            }
            if (current.lease.isExpiredOrInvalid(now)) null else restored.getAndSet(null)
        }

        override fun close() {
            restored.getAndSet(null)?.close()
        }
    }

    // The generation is bound to this attempt; no mutable failure reason escapes it.
    private inner class RestoreAttempt(private val generation: Long) {
        suspend fun restoreObserved(
            reference: StoredCertificateReference,
            now: Instant,
            onAllocated: (CachedCertificateUnlock) -> Unit,
        ): CertificateRestoreResult = RestoreHandoff(generation).use { handoff ->
            val result = withContext(ioDispatcher) {
                restoreOnIo(reference, now).also { handoff.capture(it, onAllocated) }
            }
            coroutineContext.ensureActive()
            if (result is CertificateRestoreResult.Unavailable) result
            else handoff.claim()?.let { CertificateRestoreResult.Restored(it) }
                ?: unavailable(RestoreFailure.ExpiredOrMissing)
        }

        suspend fun restoreOnIo(
            reference: StoredCertificateReference,
            now: Instant,
        ): CertificateRestoreResult {
            var rawRecord: ByteArray? = null
            var parsed: ParsedRecord? = null
            return try {
                val record = restoreDependency { storage.read() }
                rawRecord = record
                if (record == null || !restoreIsCurrent()) {
                    unavailable(RestoreFailure.ExpiredOrMissing)
                } else {
                    val observedAtNanos = restoreDependency { sessionMonotonicNanos() }
                    val parsedRecord = parseRecord(record)
                    parsed = parsedRecord
                    restoreParsed(reference, now, parsedRecord, observedAtNanos)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: RestoreDependencyFailure) {
                rejectFailure(failure.original)
            } catch (failure: IOException) {
                rejectFailure(failure)
            } catch (failure: GeneralSecurityException) {
                rejectFailure(failure)
            } catch (failure: ProviderException) {
                rejectFailure(failure)
            } catch (failure: SecurityException) {
                rejectFailure(failure)
            } catch (failure: IllegalArgumentException) {
                rejectFailure(failure)
            } catch (failure: IllegalStateException) {
                rejectFailure(failure)
            } catch (failure: BufferUnderflowException) {
                rejectFailure(failure)
            } catch (failure: DateTimeException) {
                rejectFailure(failure)
            } catch (failure: ArithmeticException) {
                rejectFailure(failure)
            } finally {
                rawRecord?.fill(0)
                parsed?.clear()
            }
        }

        private fun rejectFailure(failure: Exception): CertificateRestoreResult =
            rejectAndClear(CertificateUnlockOutcome.fromException(failure).restoreFailure())

        private fun restoreIsCurrent(): Boolean = synchronized(stateLock) {
            !restoreBlocked && invalidationGeneration.get() == generation
        }

        private fun rejectAndClear(reason: CertificateRestoreFailure): CertificateRestoreResult {
            clearIfCurrent(generation)
            return unavailable(reason)
        }

        private suspend fun restoreParsed(
            reference: StoredCertificateReference,
            now: Instant,
            parsed: ParsedRecord,
            observedAtNanos: Long,
        ): CertificateRestoreResult {
            val lease = validateRestoreLease(parsed, now, observedAtNanos)
            return if (lease == null || !matchesReference(reference, parsed)) {
                rejectAndClear(RestoreFailure.ExpiredOrMissing)
            } else {
                decryptRestoredPassword(parsed, lease)
            }
        }

        private fun validateRestoreLease(
            parsed: ParsedRecord,
            now: Instant,
            observedAtNanos: Long,
        ): CertificateUnlockLease? {
            val issuedAt = Instant.ofEpochMilli(parsed.issuedAtEpochMillis)
            val expiresAt = Instant.ofEpochMilli(parsed.expiresAtEpochMillis)
            if (!validRetention(issuedAt, expiresAt) || now.isBefore(issuedAt) || !now.isBefore(expiresAt)) return null
            val boot = checkNotNull(restoreDependency { bootTimeSource.read() }) { "Device time unavailable" }
            val retentionNanos = Duration.between(issuedAt, expiresAt).toNanos()
            val ageNanos = boot.elapsedRealtimeNanos - parsed.elapsedRealtimeNanos
            return if (boot.bootCount != parsed.bootCount || ageNanos < 0L || ageNanos >= retentionNanos) {
                null
            } else {
                CertificateUnlockLease(
                    expiresAt = expiresAt,
                    observedAtMonotonicNanos = observedAtNanos,
                    lifetimeNanos = minOf(retentionNanos - ageNanos, Duration.between(now, expiresAt).toNanos()),
                )
            }
        }

        private fun matchesReference(reference: StoredCertificateReference, parsed: ParsedRecord): Boolean {
            val expected = reference.digest()
            return try {
                MessageDigest.isEqual(expected, parsed.referenceDigest)
            } finally {
                expected.fill(0)
            }
        }

        private suspend fun decryptRestoredPassword(
            parsed: ParsedRecord,
            lease: CertificateUnlockLease,
        ): CertificateRestoreResult {
            val key = restoreDependency { keyProvider.getExisting() }
                ?: return rejectAndClear(RestoreFailure.ReauthenticationRequired)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, parsed.iv))
            val outcome = if (keyProvider is TypedCertificateUnlockKeyProvider) {
                restoreDependency { keyProvider.authenticateCipherOutcome(cipher) }
            } else if (restoreDependency { keyProvider.authenticateCipher(cipher) }) {
                CertificateUnlockOutcome.Authenticated
            } else CertificateUnlockOutcome.UnexpectedFailure
            coroutineContext.ensureActive()
            return when {
                outcome == CertificateUnlockOutcome.KeyInvalidated ->
                    rejectAndClear(outcome.restoreFailure())
                outcome != CertificateUnlockOutcome.Authenticated -> unavailable(outcome.restoreFailure())
                !restoreIsCurrent() -> unavailable(RestoreFailure.ExpiredOrMissing)
                else -> readAuthenticatedPassword(cipher, parsed, lease)
            }
        }

        private fun readAuthenticatedPassword(
            cipher: Cipher,
            parsed: ParsedRecord,
            lease: CertificateUnlockLease,
        ): CertificateRestoreResult {
            cipher.updateAAD(parsed.authenticatedHeader)
            val plainBytes = cipher.doFinal(parsed.cipherText)
            return try {
                if (plainBytes.isEmpty() || plainBytes.size > MAX_PASSWORD_BYTES) {
                    rejectAndClear(RestoreFailure.GenericFailure)
                } else {
                    val password = plainBytes.toUtf8Chars()
                    when {
                        password.isEmpty() || password.size > MAX_PASSWORD_CHARS -> {
                            password.fill('\u0000')
                            rejectAndClear(RestoreFailure.GenericFailure)
                        }
                        !restoreIsCurrent() -> {
                            password.fill('\u0000')
                            unavailable(RestoreFailure.ExpiredOrMissing)
                        }
                        else -> CertificateRestoreResult.Restored(
                            CachedCertificateUnlock(password, lease.expiresAt, lease),
                        )
                    }
                }
            } finally {
                plainBytes.fill(0)
            }
        }
    }

    private data class ParsedRecord(
        val issuedAtEpochMillis: Long,
        val expiresAtEpochMillis: Long,
        val bootCount: Int,
        val elapsedRealtimeNanos: Long,
        val referenceDigest: ByteArray,
        val iv: ByteArray,
        val cipherText: ByteArray,
        val authenticatedHeader: ByteArray,
    ) {
        fun clear() {
            referenceDigest.fill(0)
            iv.fill(0)
            cipherText.fill(0)
            authenticatedHeader.fill(0)
        }
    }

    private companion object {
        val MAGIC = byteArrayOf('J'.code.toByte(), 'F'.code.toByte(), 'M'.code.toByte(),
            'U'.code.toByte(), 'C'.code.toByte(), '0'.code.toByte(), '0'.code.toByte(),
            '2'.code.toByte())
        val MAX_RETENTION: Duration = Duration.ofHours(24)
        const val SHA_256 = "SHA-256"
        const val DIGEST_BYTES = 32
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val MIN_CIPHERTEXT_BYTES = 17
        const val MAX_CIPHERTEXT_BYTES = 8192
        const val MAX_PASSWORD_CHARS = 2048
        const val MAX_PASSWORD_BYTES = 8192
        const val AUTHENTICATED_HEADER_BYTES =
            8 + 8 + 8 + Int.SIZE_BYTES + Long.SIZE_BYTES + DIGEST_BYTES
        const val LENGTH_FIELDS_BYTES = 8
        const val MIN_RECORD_BYTES = AUTHENTICATED_HEADER_BYTES + LENGTH_FIELDS_BYTES +
            GCM_IV_BYTES + MIN_CIPHERTEXT_BYTES

        fun validRetention(issuedAt: Instant, expiresAt: Instant): Boolean = runCatching {
            expiresAt.isAfter(issuedAt) && Duration.between(issuedAt, expiresAt) <= MAX_RETENTION
        }.getOrDefault(false)

        fun isCommitLeaseValid(
            initialBootTime: CertificateUnlockBootTime,
            commitBootTime: CertificateUnlockBootTime?,
            observedAtMonotonicNanos: Long,
            retentionNanos: Long,
        ): Boolean = if (commitBootTime == null) {
            false
        } else {
            val ageNanos = commitBootTime.elapsedRealtimeNanos - observedAtMonotonicNanos
            commitBootTime.bootCount == initialBootTime.bootCount &&
                commitBootTime.elapsedRealtimeNanos >= initialBootTime.elapsedRealtimeNanos &&
                ageNanos in 0L until retentionNanos
        }

        fun createAuthenticatedHeader(
            issuedAt: Instant,
            expiresAt: Instant,
            bootTime: CertificateUnlockBootTime,
            referenceDigest: ByteArray,
        ): ByteArray {
            require(referenceDigest.size == DIGEST_BYTES)
            return ByteBuffer.allocate(AUTHENTICATED_HEADER_BYTES)
                .put(MAGIC)
                .putLong(issuedAt.toEpochMilli())
                .putLong(expiresAt.toEpochMilli())
                .putInt(bootTime.bootCount)
                .putLong(bootTime.elapsedRealtimeNanos)
                .put(referenceDigest)
                .array()
        }

        fun createRecord(
            authenticatedHeader: ByteArray,
            iv: ByteArray,
            cipherText: ByteArray,
        ): ByteArray {
            require(authenticatedHeader.size == AUTHENTICATED_HEADER_BYTES)
            require(iv.size == GCM_IV_BYTES)
            return ByteBuffer.allocate(
                authenticatedHeader.size + LENGTH_FIELDS_BYTES + iv.size + cipherText.size,
            ).put(authenticatedHeader)
                .putInt(iv.size)
                .putInt(cipherText.size)
                .put(iv)
                .put(cipherText)
                .array()
        }

        fun parseRecord(record: ByteArray): ParsedRecord {
            require(record.size in MIN_RECORD_BYTES..(
                AUTHENTICATED_HEADER_BYTES + LENGTH_FIELDS_BYTES + GCM_IV_BYTES +
                    MAX_CIPHERTEXT_BYTES
                ))
            val buffer = ByteBuffer.wrap(record)
            val magic = ByteArray(MAGIC.size).also(buffer::get)
            try {
                require(MessageDigest.isEqual(MAGIC, magic))
            } finally {
                magic.fill(0)
            }
            val issuedAt = buffer.long
            val expiresAt = buffer.long
            val bootCount = buffer.int
            val elapsedRealtimeNanos = buffer.long
            require(bootCount >= 0)
            require(elapsedRealtimeNanos >= 0L)
            val referenceDigest = ByteArray(DIGEST_BYTES).also(buffer::get)
            val ivLength = buffer.int
            val cipherLength = buffer.int
            require(ivLength == GCM_IV_BYTES)
            require(cipherLength in MIN_CIPHERTEXT_BYTES..MAX_CIPHERTEXT_BYTES)
            require(buffer.remaining() == ivLength + cipherLength)
            val iv = ByteArray(ivLength).also(buffer::get)
            val cipherText = ByteArray(cipherLength).also(buffer::get)
            val authenticatedHeader = record.copyOfRange(0, AUTHENTICATED_HEADER_BYTES)
            return ParsedRecord(
                issuedAtEpochMillis = issuedAt,
                expiresAtEpochMillis = expiresAt,
                bootCount = bootCount,
                elapsedRealtimeNanos = elapsedRealtimeNanos,
                referenceDigest = referenceDigest,
                iv = iv,
                cipherText = cipherText,
                authenticatedHeader = authenticatedHeader,
            )
        }

        fun StoredCertificateReference.digest(): ByteArray {
            val digest = MessageDigest.getInstance(SHA_256)
            digest.updateField(uri.toString())
            digest.updateField(displayName)
            digest.updateField(mimeType)
            digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(size ?: -1L).array())
            // A password for one selected entry in a multi-key container cannot authorize another.
            // Older, unbound cache records require one fresh unlock; no certificate file is touched.
            digest.updateField(selectedCertificateSha256.orEmpty())
            return digest.digest()
        }

        fun MessageDigest.updateField(value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            try {
                update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
                update(bytes)
            } finally {
                bytes.fill(0)
            }
        }

        fun CharArray.toUtf8Bytes(): ByteArray {
            val encoder = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val encoded = encoder.encode(CharBuffer.wrap(this))
            return try {
                ByteArray(encoded.remaining()).also(encoded::get)
            } finally {
                if (encoded.hasArray()) encoded.array().fill(0)
            }
        }

        fun ByteArray.toUtf8Chars(): CharArray {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val decoded = decoder.decode(ByteBuffer.wrap(this))
            return try {
                CharArray(decoded.remaining()).also(decoded::get)
            } finally {
                if (decoded.hasArray()) decoded.array().fill('\u0000')
            }
        }
    }
}

private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

private fun initEncryptCipher(
    keyProvider: CertificateUnlockKeyProvider,
    storage: CertificateUnlockRecordStorage,
    isCurrent: () -> Boolean,
): Cipher? = if (!isCurrent()) {
    null
} else {
    try {
        Cipher.getInstance(AES_GCM_TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreate())
        }
    } catch (failure: GeneralSecurityException) {
        retryEncryptCipherAfterInvalidation(failure, keyProvider, storage, isCurrent)
    } catch (failure: ProviderException) {
        retryEncryptCipherAfterInvalidation(failure, keyProvider, storage, isCurrent)
    }
}

private fun retryEncryptCipherAfterInvalidation(
    failure: Exception,
    keyProvider: CertificateUnlockKeyProvider,
    storage: CertificateUnlockRecordStorage,
    isCurrent: () -> Boolean,
): Cipher? {
    if (CertificateUnlockOutcome.fromException(failure) != CertificateUnlockOutcome.KeyInvalidated) {
        throw failure
    }
    if (!isCurrent()) return null
    val revoked = keyProvider.revoke()
    runCatching { storage.clear() }
    if (!revoked) throw failure
    return if (!isCurrent()) {
        null
    } else {
        Cipher.getInstance(AES_GCM_TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreate())
        }
    }
}

private class RestoreDependencyFailure(val original: Exception) : IllegalStateException(original)

// Implementations of the injectable storage, clock and key contracts can throw arbitrary
// exceptions. Preserve the original classification and let cancellation and Errors escape.
private inline fun <T> restoreDependency(block: () -> T): T = runCatching(block).getOrElse { failure ->
    if (failure is CancellationException || failure !is Exception) throw failure
    throw RestoreDependencyFailure(failure)
}

class AndroidKeystoreCertificateUnlockCache(
    context: android.content.Context,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @Suppress("UnusedPrivateProperty")
    private val authentication: AndroidCertificateUnlockAuthentication = AndroidCertificateUnlockAuthentication(),
) : CertificateUnlockCache {
    override val requiresExplicitRestore: Boolean = false
    override val isAwaitingAuthentication: Boolean = false
    private val dispatcher = ioDispatcher
    private val keys = AndroidKeystoreCertificateUnlockKeyProvider()
    private val legacyStorageV1 = AtomicCertificateUnlockRecordStorage(
        java.io.File(context.noBackupFilesDir, "certificate_unlock_v1.bin"),
    )
    private val legacyStorageV2 = AtomicCertificateUnlockRecordStorage(
        java.io.File(context.noBackupFilesDir, "certificate_unlock_v2.bin"),
    )
    private val delegate = EncryptedCertificateUnlockCache(
        storage = AtomicCertificateUnlockRecordStorage(
            java.io.File(context.noBackupFilesDir, "certificate_unlock_v3.bin"),
        ),
        keyProvider = keys,
        bootTimeSource = AndroidCertificateUnlockBootTimeSource(context),
        sessionMonotonicNanos = android.os.SystemClock::elapsedRealtimeNanos,
        ioDispatcher = ioDispatcher,
        persistentCacheAllowed = supportsPersistentCertificateUnlock(android.os.Build.VERSION.SDK_INT),
    )

    private suspend fun removeLegacy(): Boolean = withContext(dispatcher) {
        val revoked = runCatching { keys.revokeLegacy() }.getOrDefault(false)
        val removedV1 = runCatching { legacyStorageV1.clear() }.getOrDefault(false)
        val removedV2 = runCatching { legacyStorageV2.clear() }.getOrDefault(false)
        revoked && removedV1 && removedV2
    }

    override suspend fun store(
        reference: StoredCertificateReference,
        password: CharArray,
        issuedAt: Instant,
        expiresAt: Instant,
        observedAtMonotonicNanos: Long,
    ): Boolean = if (removeLegacy()) {
        delegate.store(reference, password, issuedAt, expiresAt, observedAtMonotonicNanos)
    } else false

    override suspend fun restore(
        reference: StoredCertificateReference,
        now: Instant,
    ): CachedCertificateUnlock? = if (removeLegacy()) delegate.restore(reference, now) else null

    override suspend fun restoreResult(
        reference: StoredCertificateReference,
        now: Instant,
    ): CertificateRestoreResult = if (removeLegacy()) {
        delegate.restoreResult(reference, now)
    } else CertificateRestoreResult.Unavailable(RestoreFailure.GenericFailure)

    override fun invalidate() = delegate.invalidate()
    override fun clear() { clearAndReport() }
    override fun clearAndReport(): Boolean {
        val revoked = delegate.clearAndReport()
        val legacyRevoked = runCatching { keys.revokeLegacy() }.getOrDefault(false)
        val legacyRemovedV1 = runCatching { legacyStorageV1.clear() }.getOrDefault(false)
        val legacyRemovedV2 = runCatching { legacyStorageV2.clear() }.getOrDefault(false)
        return revoked && (legacyRevoked || (legacyRemovedV1 && legacyRemovedV2))
    }
}

internal class AndroidCertificateUnlockBootTimeSource(
    private val context: android.content.Context,
) : CertificateUnlockBootTimeSource {
    override fun read(): CertificateUnlockBootTime? = runCatching {
        CertificateUnlockBootTime(
            bootCount = android.provider.Settings.Global.getInt(
                context.contentResolver,
                android.provider.Settings.Global.BOOT_COUNT,
            ),
            elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos(),
        )
    }.getOrNull()
}

internal class AtomicCertificateUnlockRecordStorage(
    private val file: java.io.File,
) : CertificateUnlockRecordStorage {
    private val atomicFile = android.util.AtomicFile(file)

    override fun read(): ByteArray? {
        val backup = java.io.File(file.path + ".bak")
        if (!file.exists() && !backup.exists()) return null
        return atomicFile.openRead().use { input ->
            val size = input.channel.size()
            require(size in 1..MAX_RECORD_FILE_BYTES.toLong())
            val result = ByteArray(size.toInt())
            var offset = 0
            while (offset < result.size) {
                val read = input.read(result, offset, result.size - offset)
                require(read > 0)
                offset += read
            }
            require(input.read() == -1)
            result
        }
    }

    override fun write(record: ByteArray): Boolean {
        if (record.isEmpty() || record.size > MAX_RECORD_FILE_BYTES) return false
        val parent = file.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        var output: java.io.FileOutputStream? = null
        return try {
            output = atomicFile.startWrite()
            output.write(record)
            output.flush()
            output.fd.sync()
            atomicFile.finishWrite(output)
            output = null
            restrictToOwner(file)
            true
        } catch (_: Exception) {
            output?.let(atomicFile::failWrite)
            false
        }
    }

    override fun clear(): Boolean {
        atomicFile.delete()
        return !file.exists() && !java.io.File(file.path + ".bak").exists() &&
            !java.io.File(file.path + ".new").exists()
    }

    private fun restrictToOwner(target: java.io.File) {
        target.setReadable(false, false)
        target.setWritable(false, false)
        target.setExecutable(false, false)
        target.setReadable(true, true)
        target.setWritable(true, true)
    }

    private companion object {
        const val MAX_RECORD_FILE_BYTES = 16 * 1024
    }
}

internal class AndroidKeystoreCertificateUnlockKeyProvider : TypedCertificateUnlockKeyProvider {
    override suspend fun authenticateCipher(cipher: Cipher): Boolean = true

    override suspend fun authenticateCipherOutcome(cipher: Cipher): CertificateUnlockOutcome =
        CertificateUnlockOutcome.Authenticated

    @Synchronized
    override fun getExisting(): SecretKey? {
        check(supportsPersistentCertificateUnlock(android.os.Build.VERSION.SDK_INT))
        val store = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
    }

    @Synchronized
    fun revokeLegacy(): Boolean {
        val store = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (store.containsAlias(LEGACY_KEY_ALIAS_V1)) store.deleteEntry(LEGACY_KEY_ALIAS_V1)
        if (store.containsAlias(LEGACY_KEY_ALIAS_V2)) store.deleteEntry(LEGACY_KEY_ALIAS_V2)
        return !store.containsAlias(LEGACY_KEY_ALIAS_V1) && !store.containsAlias(LEGACY_KEY_ALIAS_V2)
    }

    @Synchronized
    override fun revoke(): Boolean {
        val store = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        return !store.containsAlias(KEY_ALIAS)
    }

    @Synchronized
    override fun getOrCreate(): SecretKey {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            error("Persistent cache requires API 30")
        }
        val keyStore = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = runCatching { keyStore.getKey(KEY_ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)

        val builder = android.security.keystore.KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
        ).setKeySize(256)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            builder.setUnlockedDeviceRequired(true)
        }
        return javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        ).apply {
            init(builder.build())
        }.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dev.junta.firmamobile.certificate_unlock_aes_v3"
        const val LEGACY_KEY_ALIAS_V1 = "dev.junta.firmamobile.certificate_unlock_aes_v1"
        const val LEGACY_KEY_ALIAS_V2 = "dev.junta.firmamobile.certificate_unlock_aes_v2"
    }
}
