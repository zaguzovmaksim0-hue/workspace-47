package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import okio.utf8Size

internal class AfirmaRelayStore(
    private val clock: () -> Long = System::nanoTime,
) {
    data class Scope(val epoch: Long, val pageOrigin: String) {
        init {
            requireHttpsOrigin(pageOrigin)
        }

        internal fun normalized(): Scope = copy(pageOrigin = requireHttpsOrigin(pageOrigin))
    }

    // Identity equality is deliberate: a replacement with the same scope/id/origin
    // must not be writable or withdrawable by the previous producer.
    class ReservationLease internal constructor(
        val scope: Scope,
        val sessionId: String,
        val servletOrigin: String,
    )

    sealed interface PollResult {
        data class Ready(val text: String) : PollResult
        data object Wait : PollResult
        data object Pass : PollResult
    }

    private val mutex = Any()
    private val sessionRegistry = SessionRegistry(clock)
    private val uploadRegistry = UploadRegistry(clock)
    private val blockedOrigins = HashMap<Scope, MutableSet<String>>()
    private var retiredEpoch = Long.MIN_VALUE
    private var closed = false

    fun markBlocked(scope: Scope, servletOrigin: String): Boolean = synchronized(mutex) {
        if (closed || scope.epoch <= retiredEpoch) return@synchronized false
        val normalizedScope = scope.normalized()
        val origin = requireHttpsOrigin(servletOrigin)
        val origins = blockedOrigins.getOrPut(normalizedScope) { mutableSetOf() }
        when {
            origin in origins -> true
            origins.size >= MAX_BLOCKED_ORIGINS -> false
            else -> origins.add(origin)
        }
    }

    fun isBlocked(scope: Scope, servletOrigin: String): Boolean = synchronized(mutex) {
        !closed && scope.epoch > retiredEpoch &&
            blockedOrigins[scope.normalized()]?.contains(requireHttpsOrigin(servletOrigin)) == true
    }

    fun expectResult(
        scope: Scope,
        sessionId: String,
        servletOrigin: String?,
    ): ReservationLease? = synchronized(mutex) {
        sessionRegistry.discardExpired()
        if (closed || scope.epoch <= retiredEpoch || servletOrigin == null) null
        else sessionRegistry.expect(scope.normalized(), sessionId, requireHttpsOrigin(servletOrigin))
    }

    fun offerResult(
        lease: ReservationLease,
        text: String,
        servletOrigin: String?,
    ): Deferred<Boolean>? = synchronized(mutex) {
        sessionRegistry.discardExpired()
        if (closed || lease.scope.epoch <= retiredEpoch || servletOrigin == null) null
        else sessionRegistry.offer(lease, text, requireHttpsOrigin(servletOrigin))
    }

    fun poll(
        scope: Scope,
        sessionId: String,
        servletOrigin: String?,
    ): PollResult = synchronized(mutex) {
        if (closed || scope.epoch <= retiredEpoch || servletOrigin == null) return@synchronized PollResult.Pass
        val normalizedScope = scope.normalized()
        val requestedOrigin = requireHttpsOrigin(servletOrigin)
        sessionRegistry.poll(normalizedScope, sessionId, requestedOrigin) { boundOrigin ->
            blockedOrigins[normalizedScope]?.contains(boundOrigin) == true
        }
    }

    fun withdraw(lease: ReservationLease): Boolean =
        synchronized(mutex) {
            if (closed || lease.scope.epoch <= retiredEpoch) false
            else sessionRegistry.withdraw(lease)
        }

    fun putUpload(scope: Scope, fileId: String, data: String): Boolean =
        synchronized(mutex) {
            if (closed || scope.epoch <= retiredEpoch) {
                false
            } else {
                val accepted = uploadRegistry.put(scope.normalized(), fileId, data)
                if (accepted) invalidate(scope.epoch - 1)
                accepted
            }
        }

    fun takeUpload(scope: Scope, fileId: String): String? =
        synchronized(mutex) {
            if (closed || scope.epoch <= retiredEpoch) null else uploadRegistry.take(scope.normalized(), fileId)
        }

    fun close(): Unit = synchronized(mutex) {
        closed = true
        invalidate()
    }

    fun invalidate(throughEpoch: Long? = null): Unit = synchronized(mutex) {
        if (throughEpoch == null) {
            blockedOrigins.clear()
            sessionRegistry.invalidate()
            uploadRegistry.invalidate()
        } else {
            retiredEpoch = maxOf(retiredEpoch, throughEpoch)
            blockedOrigins.keys.removeAll { it.epoch <= retiredEpoch }
            sessionRegistry.invalidateThrough(retiredEpoch)
            uploadRegistry.invalidateThrough(retiredEpoch)
        }
    }

    private class Session(
        val lease: ReservationLease,
        var phaseStartedAt: Long,
    ) {
        var text: String? = null
        // Local poll consumption only; it is not a server receipt or submission confirmation.
        val consumed = CompletableDeferred<Boolean>()

        fun isExpired(now: Long): Boolean =
            MonotonicSecurityTime.isExpiredOrInvalid(phaseStartedAt, RESULT_TTL_NANOS, now)
    }

    // All callers own the outer store mutex. Detach before completing deferreds:
    // a waiting coroutine may synchronously enter the store again.
    private class SessionRegistry(private val clock: () -> Long) {
        private val sessions = HashMap<Pair<Scope, String>, Session>()

        fun discardExpired() {
            val now = clock()
            discardWhere { it.isExpired(now) }
        }

        fun expect(scope: Scope, sessionId: String, servletOrigin: String): ReservationLease? {
            val key = scope to sessionId
            if (!isValidId(sessionId) || key in sessions || sessions.size >= MAX_RELAY_RESERVATIONS) return null
            val lease = ReservationLease(scope, sessionId, servletOrigin)
            sessions[key] = Session(lease, clock())
            return lease
        }

        fun offer(lease: ReservationLease, text: String, servletOrigin: String): Deferred<Boolean>? {
            val session = sessions[lease.scope to lease.sessionId] ?: return null
            val now = clock()
            val owned = session.lease === lease && lease.servletOrigin == servletOrigin
            val available = session.text == null && !session.isExpired(now)
            val retained = sessions.values.sumOf { it.text?.length?.toLong() ?: 0L }
            val fits = text.length in 1..AFIRMA_MAX_RESULT_CHARS && retained + text.length <= MAX_RETAINED_RESULT_CHARS
            return if (owned && available && fits) {
                session.text = text
                session.phaseStartedAt = now
                session.consumed
            } else null
        }

        fun poll(
            scope: Scope,
            sessionId: String,
            requestedServletOrigin: String,
            isOriginBlocked: (String) -> Boolean,
        ): PollResult {
            val session = sessions[scope to sessionId] ?: return PollResult.Pass
            val bound = session.lease.servletOrigin
            val text = session.text
            return when {
                requestedServletOrigin != bound || !isOriginBlocked(bound) -> PollResult.Pass
                session.isExpired(clock()) -> {
                    remove(session, consumed = false)
                    PollResult.Pass
                }
                text == null -> PollResult.Wait
                else -> {
                    remove(session, consumed = true)
                    PollResult.Ready(text)
                }
            }
        }

        fun withdraw(lease: ReservationLease): Boolean {
            val session = sessions[lease.scope to lease.sessionId]?.takeIf { it.lease === lease } ?: return false
            remove(session, consumed = false)
            return true
        }

        fun invalidate() = discardWhere { true }

        fun invalidateThrough(epoch: Long) = discardWhere { it.lease.scope.epoch <= epoch }

        private fun discardWhere(predicate: (Session) -> Boolean) {
            val discarded = sessions.values.filter(predicate)
            discarded.forEach {
                sessions.remove(it.lease.scope to it.lease.sessionId)
                it.text = null
            }
            discarded.forEach { it.consumed.complete(false) }
        }

        private fun remove(session: Session, consumed: Boolean) {
            sessions.remove(session.lease.scope to session.lease.sessionId)
            session.consumed.complete(consumed)
        }
    }

    private class PendingUpload(
        val scope: Scope,
        val fileId: String,
        val data: String,
        val createdAtNanos: Long,
    )

    private class UploadRegistry(private val clock: () -> Long) {
        private val mutex = Any()
        private var pendingUpload: PendingUpload? = null

        fun put(scope: Scope, fileId: String, data: String): Boolean = synchronized(mutex) {
            purgeExpired()
            val exceedsWireLimit = !fitsRelayUploadBudget(data)
            if (!isValidId(fileId) || exceedsWireLimit ||
                pendingUpload?.let { it.scope.epoch >= scope.epoch } == true
            ) {
                false
            } else {
                pendingUpload = PendingUpload(scope, fileId, data, clock())
                true
            }
        }

        fun take(scope: Scope, fileId: String): String? = synchronized(mutex) {
            purgeExpired()
            val upload = pendingUpload
            if (upload == null || upload.scope != scope || upload.fileId != fileId) {
                null
            } else {
                pendingUpload = null
                upload.data
            }
        }

        fun invalidate(): Unit = synchronized(mutex) {
            pendingUpload = null
        }

        fun invalidateThrough(epoch: Long): Unit = synchronized(mutex) {
            if (pendingUpload?.scope?.epoch?.let { it <= epoch } == true) pendingUpload = null
        }

        private fun purgeExpired() {
            val upload = pendingUpload
            if (upload != null &&
                MonotonicSecurityTime.isExpiredOrInvalid(upload.createdAtNanos, UPLOAD_TTL_NANOS, clock())
            ) pendingUpload = null
        }
    }
}

internal fun fitsRelayUploadBudget(text: String, limit: Int = AfirmaDeferredInvocation.MAX_WIRE_BYTES): Boolean =
    text.length <= limit && text.utf8Size() <= limit

private fun isValidId(value: String): Boolean = AfirmaServletInvocationParser.SESSION_ID.matches(value)

private fun requireHttpsOrigin(value: String): String {
    val uri = runCatching { URI(value) }.getOrNull()
        ?: throw IllegalArgumentException("Invalid HTTPS origin")
    val host = uri.host?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("Invalid HTTPS origin")
    require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS origins are accepted" }
    require(!uri.isOpaque) { "Invalid HTTPS origin" }
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
        "Invalid HTTPS origin"
    }
    require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") { "Invalid HTTPS origin" }
    val port = uri.port
    require(port == -1 || port in MIN_PORT..MAX_PORT) { "Invalid HTTPS origin" }
    return when {
        port == -1 || port == DEFAULT_HTTPS_PORT -> "https://$host"
        else -> "https://$host:$port"
    }
}

// Preserve the full single-result protocol budget; fail admission instead of evicting a live owner.
private const val MAX_RELAY_RESERVATIONS = 128
private const val MAX_RETAINED_RESULT_CHARS = 2L * AFIRMA_MAX_RESULT_CHARS
private const val MAX_BLOCKED_ORIGINS = 4
private const val RESULT_TTL_NANOS = 10L * 60L * 1_000_000_000L
private const val UPLOAD_TTL_NANOS = 2L * 60L * 1_000_000_000L
private const val DEFAULT_HTTPS_PORT = 443
private const val MIN_PORT = 1
private const val MAX_PORT = 65535

internal suspend fun AfirmaRelayStore.awaitReceipt(receipt: Deferred<Boolean>, timeoutMillis: Long): Boolean =
    withTimeoutOrNull(timeoutMillis) { receipt.await() } ?: false
