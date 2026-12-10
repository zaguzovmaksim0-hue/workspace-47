package dev.junta.firmamobile.certificate

import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.io.Closeable
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant

sealed interface CertificateSessionState {
    data object Empty : CertificateSessionState

    data class Locked(val summary: CertificateSummary) : CertificateSessionState

    data class Unlocked(
        val summary: CertificateSummary,
        val expiresAt: Instant,
    ) : CertificateSessionState
}

internal fun interface SensitiveCertificateFingerprintObserver {
    fun onCleared(allZero: Boolean)
}

internal data class CertificateUnlockLease(
    val expiresAt: Instant,
    internal val observedAtMonotonicNanos: Long,
    internal val lifetimeNanos: Long,
) {
    init {
        require(lifetimeNanos > 0L)
    }

    internal fun isExpiredOrInvalid(nowNanos: Long): Boolean =
        MonotonicSecurityTime.isExpiredOrInvalid(
            observedAtMonotonicNanos,
            lifetimeNanos,
            nowNanos,
        )

    internal fun remaining(nowNanos: Long): Duration = MonotonicSecurityTime.remaining(
        observedAtMonotonicNanos,
        lifetimeNanos,
        nowNanos,
    )
}

internal class CertificateSigningSnapshot(
    val summary: CertificateSummary,
    fingerprint: ByteArray,
    internal val generation: Long = 0L,
    private val observer: SensitiveCertificateFingerprintObserver =
        SensitiveCertificateFingerprintObserver {},
) : Closeable {
    init {
        require(fingerprint.size == SHA_256_BYTES)
        require(generation >= 0L)
    }

    private var ownedFingerprint: ByteArray? = fingerprint

    @Synchronized
    internal fun <T> withFingerprint(block: (ByteArray) -> T): T =
        block(checkNotNull(ownedFingerprint) { "Certificate snapshot is closed" })

    @Synchronized
    override fun close() {
        val fingerprint = ownedFingerprint ?: return
        fingerprint.fill(0)
        observer.onCleared(fingerprint.all { it == 0.toByte() })
        ownedFingerprint = null
    }

    private companion object {
        const val SHA_256_BYTES = 32
    }
}

class CertificateSession internal constructor(
    private val clock: Clock = Clock.systemUTC(),
    private val unlockDuration: Duration = Duration.ofHours(24),
    private val fingerprintObserver: SensitiveCertificateFingerprintObserver =
        SensitiveCertificateFingerprintObserver {},
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
) {
    private var unlockedIdentity: UnlockedIdentity? = null
    private var lastSummary: CertificateSummary? = null
    private var unlockLease: CertificateUnlockLease? = null

    // Every unlock and forget starts a new selection: a review taken before it never signs after it, even for
    // the identical certificate (forget then re-unlock, or A to B to A).
    private var generation = 0L
    private val generationObservers = mutableSetOf<() -> Unit>()

    @Synchronized
    internal fun currentGeneration(): Long {
        expireIfNeeded()
        return generation
    }

    internal fun isCertificateValidNow(certificate: java.security.cert.X509Certificate): Boolean = runCatching {
        certificate.checkValidity(java.util.Date.from(clock.instant()))
    }.isSuccess

    /** Registration and generation comparison are atomic with lock/replacement. */
    @Synchronized
    internal fun observeGeneration(expected: Long, revoke: () -> Unit): AutoCloseable {
        expireIfNeeded()
        if (generation == expected) generationObservers.add(revoke) else revoke()
        return AutoCloseable { synchronized(this) { generationObservers.remove(revoke) } }
    }

    @Synchronized
    internal fun <T> withGeneration(expected: Long, identity: UnlockedIdentity, action: () -> T): T {
        expireIfNeeded()
        check(expected == generation && unlockedIdentity === identity) { "Certificate authorization revoked" }
        return action()
    }

    private fun advanceGeneration() {
        check(generation != Long.MAX_VALUE)
        generation++
        val observers = generationObservers.toList()
        generationObservers.clear()
        observers.forEach { observer -> runCatching { observer() } }
    }

    init {
        require(!unlockDuration.isNegative && !unlockDuration.isZero)
        MonotonicSecurityTime.durationNanos(unlockDuration)
    }

    @Synchronized
    fun unlock(identity: UnlockedIdentity) {
        val now = clock.instant()
        val lease = createUnlockLease(
            expiresAt = now.plus(unlockDuration),
            lifetime = unlockDuration,
            now = now,
        )
        unlock(identity, lease, now)
    }

    @Synchronized
    fun unlock(identity: UnlockedIdentity, expiresAt: Instant) {
        val now = clock.instant()
        val lifetime = runCatching { Duration.between(now, expiresAt) }
            .getOrElse { throw IllegalArgumentException("Invalid certificate unlock expiry", it) }
        val lease = createUnlockLease(expiresAt, lifetime, now)
        unlock(identity, lease, now)
    }

    @Synchronized
    internal fun createUnlockLease(
        expiresAt: Instant,
        lifetime: Duration,
    ): CertificateUnlockLease = createUnlockLease(expiresAt, lifetime, clock.instant())

    private fun createUnlockLease(
        expiresAt: Instant,
        lifetime: Duration,
        now: Instant,
    ): CertificateUnlockLease {
        require(expiresAt.isAfter(now))
        require(!expiresAt.isAfter(now.plus(unlockDuration)))
        require(!lifetime.isNegative && !lifetime.isZero && lifetime <= unlockDuration)
        return CertificateUnlockLease(
            expiresAt = expiresAt,
            observedAtMonotonicNanos = monotonicNanos(),
            lifetimeNanos = MonotonicSecurityTime.durationNanos(lifetime),
        )
    }

    @Synchronized
    internal fun unlock(identity: UnlockedIdentity, lease: CertificateUnlockLease) {
        unlock(identity, lease, clock.instant())
    }

    private fun unlock(
        identity: UnlockedIdentity,
        lease: CertificateUnlockLease,
        now: Instant,
    ) {
        require(lease.expiresAt.isAfter(now))
        require(lease.lifetimeNanos <= MonotonicSecurityTime.durationNanos(unlockDuration))
        identity.certificate.checkValidity(java.util.Date.from(now))
        val currentMonotonic = monotonicNanos()
        require(!lease.isExpiredOrInvalid(currentMonotonic))
        unlockedIdentity = identity
        lastSummary = identity.summary.copy(
            ownerName = CertificateDisplayNamePolicy.visibleLabel(identity.summary.ownerName),
            issuerName = CertificateDisplayNamePolicy.visibleLabel(identity.summary.issuerName),
        )
        unlockLease = lease
        advanceGeneration()
    }

    @Synchronized
    fun lock() {
        unlockedIdentity = null
        unlockLease = null
        advanceGeneration()
    }

    @Synchronized
    fun forget() {
        unlockedIdentity = null
        lastSummary = null
        unlockLease = null
        advanceGeneration()
    }

    @Synchronized
    fun onAppBackgrounded() {
        expireIfNeeded()
    }

    @Synchronized
    fun onMemoryPressure() = lock()

    @Synchronized
    fun state(): CertificateSessionState {
        expireIfNeeded()
        val identity = unlockedIdentity
        val lease = unlockLease
        return when {
            identity != null && lease != null -> CertificateSessionState.Unlocked(
                checkNotNull(lastSummary),
                lease.expiresAt,
            )
            lastSummary != null -> CertificateSessionState.Locked(checkNotNull(lastSummary))
            else -> CertificateSessionState.Empty
        }
    }

    @Synchronized
    internal fun identityForSigning(): UnlockedIdentity? {
        expireIfNeeded()
        return unlockedIdentity
    }

    @Synchronized
    internal fun signingSnapshot(): CertificateSigningSnapshot? {
        expireIfNeeded()
        val identity = unlockedIdentity ?: return null
        val encoded = try {
            identity.certificate.encoded
        } catch (_: Exception) {
            return null
        }
        val fingerprint = try {
            MessageDigest.getInstance(SHA_256).digest(encoded)
        } finally {
            encoded.fill(0)
        }
        return CertificateSigningSnapshot(
            summary = checkNotNull(lastSummary),
            fingerprint = fingerprint,
            generation = generation,
            observer = fingerprintObserver,
        )
    }

    @Synchronized
    internal fun identityForSigning(
        expected: CertificateSigningSnapshot,
    ): UnlockedIdentity? {
        expireIfNeeded()
        val identity = unlockedIdentity?.takeIf { expected.generation == generation } ?: return null
        val encoded = try {
            identity.certificate.encoded
        } catch (_: Exception) {
            return null
        }
        val currentFingerprint = try {
            MessageDigest.getInstance(SHA_256).digest(encoded)
        } finally {
            encoded.fill(0)
        }
        return try {
            val matches = try {
                expected.withFingerprint { expectedFingerprint ->
                    MessageDigest.isEqual(expectedFingerprint, currentFingerprint)
                }
            } catch (_: IllegalStateException) {
                false
            }
            identity.takeIf { matches }
        } finally {
            currentFingerprint.fill(0)
        }
    }

    /** Returns an identity view that linearizes private-key entry under this session's monitor. */
    @Synchronized
    internal fun revocableIdentityForSigning(
        expected: CertificateSigningSnapshot,
    ): UnlockedIdentity? = identityForSigning(expected)?.gatedBy(
        object : PrivateKeyAccessGate {
            override fun <T> access(
                privateKey: java.security.PrivateKey,
                block: (java.security.PrivateKey) -> T,
            ): T = synchronized(this@CertificateSession) {
                check(identityForSigning(expected) != null) { "Signing authorization revoked" }
                block(privateKey)
            }
        },
    )

    private fun expireIfNeeded() {
        val lease = unlockLease ?: return
        val civilNow = clock.instant()
        val monotonicNow = runCatching(monotonicNanos).getOrNull()
        val certificateValid = runCatching {
            checkNotNull(unlockedIdentity).certificate.checkValidity(java.util.Date.from(civilNow))
        }.isSuccess
        if (!certificateValid || !civilNow.isBefore(lease.expiresAt) ||
            monotonicNow == null ||
            lease.isExpiredOrInvalid(monotonicNow)
        ) {
            lock()
        }
    }

    private companion object {
        const val SHA_256 = "SHA-256"
    }
}
