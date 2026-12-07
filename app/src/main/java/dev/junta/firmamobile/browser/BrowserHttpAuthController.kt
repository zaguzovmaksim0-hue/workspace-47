package dev.junta.firmamobile.browser

import java.util.UUID

/** Adapter for one platform callback. Implementations run on the UI thread. */
interface HttpAuthReply {
    fun proceed(username: String, password: String)
    fun cancel()
}

internal data class BrowserHttpAuthPrompt(val token: UUID, val scope: HttpAuthScope)

/** Owns a real request, never a saved username/password or a synthetic retry.
 * All access is confined to the WebView/UI thread. */
internal class BrowserHttpAuthController<Owner : Any>(
    private val isCurrent: (Owner, Long) -> Boolean,
    private val canRespond: () -> Boolean,
    private val onPrompt: (BrowserHttpAuthPrompt?) -> Unit,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private class Pending<Owner>(
        val owner: Owner, val epoch: Long, val scope: HttpAuthScope,
        val reply: HttpAuthReply, val born: Long,
    ) {
        val token: UUID = UUID.randomUUID()
        var answered = false

        fun cancelReply() {
            if (answered) return
            answered = true
            runCatching { reply.cancel() }
        }
    }
    private var pending: Pending<Owner>? = null
    private var generation: Any = Any()
    private var closed = false
    val hasPending: Boolean get() = pending != null

    fun offer(owner: Owner, epoch: Long, pageUrl: String, host: String, realm: String, reply: HttpAuthReply): Boolean {
        val scope = HttpAuthScope.from(pageUrl, host, realm)
        val original = pending
        if (original != null && original.reply === reply) {
            return keepDuplicate(original, owner, epoch, scope)
        }
        val before = generation
        val born = runCatching(nowNanos).getOrNull()
        if (scope == null || born == null || !canOffer(owner, epoch, before)) {
            runCatching { reply.cancel() }
            return false
        }
        val request = Pending(owner, epoch, scope, reply, born)
        generation = request.token
        pending = request
        try {
            onPrompt(BrowserHttpAuthPrompt(request.token, scope))
        } catch (_: Exception) {
            cancelRequest(request)
            return false
        }
        if (pending !== request) return false
        if (!eligible(request) || pending !== request) { cancelRequest(request); return false }
        return true
    }

    private fun keepDuplicate(request: Pending<Owner>, owner: Owner, epoch: Long, scope: HttpAuthScope?): Boolean {
        val matches = request.owner === owner && request.epoch == epoch && request.scope == scope
        val usable = matches && eligible(request) && pending === request
        if (!usable) cancelRequest(request)
        return usable
    }

    private fun canOffer(owner: Owner, epoch: Long, before: Any): Boolean {
        if (closed || pending != null) return false
        val current = runCatching { isCurrent(owner, epoch) && canRespond() }.getOrDefault(false)
        return current && !closed && pending == null && generation === before
    }

    fun confirm(token: UUID, username: String, password: String): Boolean {
        val request = pending?.takeIf { it.token == token } ?: return false
        if (!eligible(request) || pending !== request) { cancelRequest(request); return false }
        if (!validCredentials(username, password)) return false
        pending = null
        try {
            onPrompt(null)
        } catch (_: Exception) {
            request.cancelReply()
            return false
        }
        // Dismiss clears the UI buffers; Android requires Strings for this one call.
        // Navigation, invalidation or a newer challenge during dismissal revokes it.
        if (!eligible(request) || pending != null) { request.cancelReply(); return false }
        request.answered = true
        return try {
            request.reply.proceed(username, password)
            true
        } catch (_: Exception) {
            // Chromium might have received proceed already. Never answer twice.
            false
        }
    }

    fun cancel(token: UUID) { pending?.takeIf { it.token == token }?.let(::cancelRequest) }
    fun invalidate() { generation = Any(); pending?.let(::cancelRequest) }
    fun tick() { pending?.takeIf { !eligible(it) }?.let(::cancelRequest) }
    fun close() { closed = true; invalidate() }

    private fun eligible(request: Pending<Owner>): Boolean {
        val live = runCatching {
            val elapsed = nowNanos() - request.born
            elapsed in 0 until LIFETIME_NANOS && isCurrent(request.owner, request.epoch) && canRespond()
        }.getOrDefault(false)
        return live && !closed && generation === request.token
    }

    private fun cancelRequest(request: Pending<Owner>) {
        if (pending === request) {
            pending = null
            generation = Any()
            runCatching { onPrompt(null) }
        }
        request.cancelReply()
    }
    companion object {
        private const val LIFETIME_NANOS = 120_000_000_000L
        fun validCredentials(username: String, password: String): Boolean =
            username.length in 1..1024 && password.length <= 4096 &&
                username.none(::lineControl) && password.none(::lineControl)
        private fun lineControl(ch: Char) = ch == '\u0000' || ch == '\r' || ch == '\n'
    }
}
