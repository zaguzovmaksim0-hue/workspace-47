package dev.junta.firmamobile.browser

import dev.junta.firmamobile.browser.download.DownloadTransferAuthorization
import java.net.URI
import dev.junta.firmamobile.security.MonotonicSecurityTime

internal data class InteractiveTlsSelection(val fingerprint: String?, val generation: Long)

internal data class InteractiveTlsEndpoint(val host: String, val port: Int) {
    fun matches(candidate: InteractiveTlsEndpoint) =
        host.equals(candidate.host, ignoreCase = true) && port == candidate.port
}

/** Process-local, revocable proof of an explicit TLS callback decision. No key is retained. */
internal class InteractiveTlsDownloadLease<Owner : Any>(
    private val owner: Owner,
    private var epoch: Long,
    private val endpoint: InteractiveTlsEndpoint,
    private val fingerprint: String,
    private val issuedAtNanos: Long,
    private val generation: Long = 0L,
) {
    private var revoked = false
    private var transfer: DownloadTransferAuthorization? = null

    @Synchronized
    fun reserve(url: URI, method: String): DownloadTransferAuthorization? {
        val port = if (url.port == -1) DEFAULT_HTTPS_PORT else url.port
        val scope = url.host?.let { InteractiveTlsEndpoint(it, port) }
        val scoped = scope?.let(endpoint::matches) == true && url.rawUserInfo == null && url.rawFragment == null
        val allowed = scoped && url.scheme.equals("https", ignoreCase = true) && method in setOf("GET", "POST")
        if (!allowed || revoked || transfer?.isClosed() == false) return null
        return DownloadTransferAuthorization(url, method).also { transfer = it }
    }

    @Synchronized
    fun advance(candidateOwner: Owner, oldEpoch: Long, nextEpoch: Long, candidate: InteractiveTlsEndpoint?): Boolean {
        val sameEndpoint = candidate != null && endpoint.matches(candidate)
        val sameOwner = owner === candidateOwner && epoch == oldEpoch
        if (revoked || !sameOwner || !sameEndpoint) {
            revoke()
            return false
        }
        epoch = nextEpoch
        return true
    }

    @Synchronized
    fun currentEpoch() = epoch

    @Synchronized
    fun permits(
        candidateOwner: Owner,
        candidateEpoch: Long,
        candidateEndpoint: InteractiveTlsEndpoint,
        selection: InteractiveTlsSelection,
        nowNanos: Long,
    ): Boolean {
        if (selection.generation != generation || selection.fingerprint != fingerprint ||
            MonotonicSecurityTime.isExpiredOrInvalid(issuedAtNanos, LIFETIME_NANOS, nowNanos)
        ) revoke()
        return !revoked && owner === candidateOwner && epoch == candidateEpoch && endpoint.matches(candidateEndpoint)
    }

    @Synchronized
    fun revoke() { revoked = true; transfer?.close() }

    companion object {
        private const val DEFAULT_HTTPS_PORT = 443
        const val LIFETIME_NANOS = 600_000_000_000L
    }
}
