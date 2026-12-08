package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull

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
        if (closed || scope.epoch <= retiredEpoch || servletOrigin == null) null
        else sessionRegistry.expect(scope.normalized(), sessionId, requireHttpsOrigin(servletOrigin))
    }

    fun offerResult(
        lease: ReservationLease,
        text: String,
        servletOrigin: String?,
    ): Deferred<Boolean>? = synchronized(mutex) {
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
        val createdAtNanos: Long,
        val lease: ReservationLease,
    ) {
        var text: String? = null
        // Local poll consumption only; it is not a server receipt or submission confirmation.
        val consumed = CompletableDeferred<Boolean>()
    }

    private class SessionRegistry(private val clock: () -> Long) {
        private val mutex = Any()
        private val sessions = HashMap<Scope, HashMap<String, Session>>()

        fun expect(scope: Scope, sessionId: String, servletOrigin: String): ReservationLease? =
            synchronized(mutex) {
                if (!isValidId(sessionId)) return@synchronized null
                val existing = sessions[scope]?.get(sessionId)
                if (existing != null && !isExpired(existing)) return@synchronized null
                if (existing != null) remove(scope, sessionId, consumed = false)
                val lease = ReservationLease(scope, sessionId, servletOrigin)
                sessions.getOrPut(scope) { HashMap() }[sessionId] = Session(clock(), lease)
                lease
            }

        fun offer(
            lease: ReservationLease,
            text: String,
            servletOrigin: String,
        ): Deferred<Boolean>? = synchronized(mutex) {
            if (text.isEmpty() || text.length > AFIRMA_MAX_RESULT_CHARS) return@synchronized null
            val session = sessions[lease.scope]?.get(lease.sessionId) ?: return@synchronized null
            val ownsSession = session.lease === lease && lease.servletOrigin == servletOrigin
            if (!ownsSession || session.text != null || isExpired(session)) {
                null
            } else {
                session.text = text
                session.consumed
            }
        }

        fun poll(
            scope: Scope,
            sessionId: String,
            requestedServletOrigin: String,
            isOriginBlocked: (String) -> Boolean,
        ): PollResult = synchronized(mutex) {
            val session = sessions[scope]?.get(sessionId) ?: return@synchronized PollResult.Pass
            val boundOrigin = session.lease.servletOrigin
            if (requestedServletOrigin != boundOrigin || !isOriginBlocked(boundOrigin)) {
                return@synchronized PollResult.Pass
            }
            val text = session.text
            when {
                isExpired(session) -> {
                    remove(scope, sessionId, consumed = false)
                    PollResult.Pass
                }
                text != null -> {
                    remove(scope, sessionId, consumed = true)
                    PollResult.Ready(text)
                }
                else -> PollResult.Wait
            }
        }

        fun withdraw(lease: ReservationLease): Boolean = synchronized(mutex) {
            sessions[lease.scope]?.get(lease.sessionId)?.lease === lease &&
                remove(lease.scope, lease.sessionId, consumed = false)
        }

        private fun isExpired(session: Session): Boolean =
            session.text == null && clock() - session.createdAtNanos >= RESULT_TTL_NANOS

        fun invalidate(): Unit = synchronized(mutex) {
            val abandoned = sessions.values.flatMap { it.values }
            sessions.clear()
            abandoned.forEach { it.consumed.complete(false) }
        }

        fun invalidateThrough(epoch: Long): Unit = synchronized(mutex) {
            val retired = sessions.keys.filter { it.epoch <= epoch }
            retired.forEach { scope ->
                sessions.remove(scope)?.values?.forEach { it.consumed.complete(false) }
            }
        }

        private fun remove(scope: Scope, sessionId: String, consumed: Boolean): Boolean {
            val bySession = sessions[scope]
            val session = bySession?.remove(sessionId)
            if (session == null) return false
            session.consumed.complete(consumed)
            if (bySession.isEmpty()) sessions.remove(scope)
            return true
        }
    }

    private class PendingUpload(
        val scope: Scope,
        val fileId: String,
        val data: String,
        val expiresAtNanos: Long,
    )

    private class UploadRegistry(private val clock: () -> Long) {
        private val mutex = Any()
        private var pendingUpload: PendingUpload? = null

        fun put(scope: Scope, fileId: String, data: String): Boolean = synchronized(mutex) {
            purgeExpired()
            val exceedsWireLimit =
                data.toByteArray(Charsets.UTF_8).size > AfirmaDeferredInvocation.MAX_WIRE_BYTES
            if (!isValidId(fileId) || exceedsWireLimit ||
                pendingUpload?.let { it.scope.epoch >= scope.epoch } == true
            ) {
                false
            } else {
                pendingUpload = PendingUpload(scope, fileId, data, clock() + UPLOAD_TTL_NANOS)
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
            if (upload != null && clock() >= upload.expiresAtNanos) pendingUpload = null
        }
    }
}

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

private const val MAX_BLOCKED_ORIGINS = 4
private const val RESULT_TTL_NANOS = 10L * 60L * 1_000_000_000L
private const val UPLOAD_TTL_NANOS = 2L * 60L * 1_000_000_000L
private const val DEFAULT_HTTPS_PORT = 443
private const val MIN_PORT = 1
private const val MAX_PORT = 65535

internal suspend fun AfirmaRelayStore.awaitReceipt(receipt: Deferred<Boolean>, timeoutMillis: Long): Boolean =
    withTimeoutOrNull(timeoutMillis) { receipt.await() } ?: false
