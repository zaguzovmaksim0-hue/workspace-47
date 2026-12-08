package dev.junta.firmamobile.network

import android.net.http.X509TrustManagerExtensions
import androidx.annotation.Keep
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLContext
import java.net.Socket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

internal fun interface HostChainTrust {
    fun check(chain: Array<X509Certificate>, authType: String, host: String): List<X509Certificate>
}

/** Completes a server chain with narrowly matched bundled intermediates.
 * Trust is still established exclusively by [delegate]; hostname checking
 * remains with OkHttp.
 */
internal class ChainCompletingTrustManager(
    private val delegate: X509ExtendedTrustManager = defaultTrustManager(),
    bundledIntermediates: List<X509Certificate> = BundledIntermediates.certificates,
    clock: Clock = Clock.systemUTC(),
    hostTrust: HostChainTrust? = null,
) : X509ExtendedTrustManager() {
    private val completion = CertificateChainCompletion(bundledIntermediates, clock)
    private val hostChecker by lazy { hostTrust ?: platformHostTrust(delegate) }

    // Android discovers this host-aware overload by its signature, including in a minified release.
    @Keep
    fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, host: String): List<X509Certificate> {
        require(host.isNotBlank())
        // Network Security Config may select different trust anchors for each host.
        val verifier = hostChecker
        return checkWithCompletion(chain) { candidate -> verifier.check(candidate, authType, host) }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        checkWithCompletion(chain) { candidate -> delegate.checkServerTrusted(candidate, authType) }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        checkWithCompletion(chain) { candidate -> delegateServerCheck(candidate, authType, socket, null) }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        checkWithCompletion(chain) { candidate -> delegateServerCheck(candidate, authType, null, engine) }
    }

    private fun <T : Any> checkWithCompletion(chain: Array<X509Certificate>, verify: (Array<X509Certificate>) -> T): T =
        try {
            verify(chain)
        } catch (original: CertificateException) {
            var accepted: T? = null
            completion.find(chain) { candidate -> accepted = verify(candidate) }
            accepted ?: throw original
        }

    private fun delegateServerCheck(
        chain: Array<X509Certificate>,
        authType: String,
        socket: Socket?,
        engine: SSLEngine?,
    ) {
        when {
            socket != null -> delegate.checkServerTrusted(chain, authType, socket)
            engine != null -> delegate.checkServerTrusted(chain, authType, engine)
            else -> delegate.checkServerTrusted(chain, authType)
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        delegate.checkClientTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        delegate.checkClientTrusted(chain, authType, socket)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        delegate.checkClientTrusted(chain, authType, engine)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers

    private companion object {
        fun platformHostTrust(delegate: X509ExtendedTrustManager): HostChainTrust {
            val extensions = try {
                X509TrustManagerExtensions(delegate)
            } catch (unsupported: IllegalArgumentException) {
                throw CertificateException("Host-aware certificate validation is unavailable", unsupported)
            }
            return HostChainTrust { chain, authType, host -> extensions.checkServerTrusted(chain, authType, host) }
        }

        fun defaultTrustManager(): X509ExtendedTrustManager {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            return factory.trustManagers
                .filterIsInstance<X509ExtendedTrustManager>()
                .firstOrNull()
                ?: error("No X509ExtendedTrustManager is available")
        }
    }
}

/** Bounded path search only; the validation callback must still establish platform trust. */
internal class CertificateChainCompletion(
    intermediates: List<X509Certificate>,
    private val clock: Clock,
) {
    // Snapshot once: a caller-owned mutable list cannot change the path policy after construction.
    private val bundled = intermediates.take(MAX_CANDIDATES + 1)

    fun find(
        chain: Array<X509Certificate>,
        validate: (Array<X509Certificate>) -> Unit,
    ): Array<X509Certificate>? {
        if (!canComplete(chain)) return null
        val candidates = (chain.drop(1) + bundled).distinct()
        return if (candidates.size <= MAX_CANDIDATES) {
            search(chain.first(), IssuerGraph(candidates, clock.instant()), validate)
        } else {
            null
        }
    }

    private fun search(
        leaf: X509Certificate,
        issuers: IssuerGraph,
        validate: (Array<X509Certificate>) -> Unit,
    ): Array<X509Certificate>? {
        val pending = ArrayDeque<List<X509Certificate>>()
        pending.add(listOf(leaf))
        var attempts = 0
        var accepted: Array<X509Certificate>? = null
        while (accepted == null && attempts < MAX_ATTEMPTS && pending.isNotEmpty()) {
            val path = pending.removeFirst()
            if (path.size >= MAX_CHAIN_LENGTH) continue
            val extensions = extend(path, issuers)
            while (accepted == null && attempts < MAX_ATTEMPTS && extensions.hasNext()) {
                val completed = extensions.next()
                attempts++
                if (isTrusted(completed, validate)) accepted = completed else pending.add(completed.toList())
            }
        }
        return accepted
    }

    private fun canComplete(chain: Array<X509Certificate>): Boolean =
        chain.isNotEmpty() && chain.size <= MAX_CHAIN_LENGTH && bundled.size <= MAX_CANDIDATES

    private fun extend(
        path: List<X509Certificate>,
        graph: IssuerGraph,
    ): Iterator<Array<X509Certificate>> =
        graph.issuers(path.last()).asSequence()
            .filterNot { it in path }
            .map { (path + it).toTypedArray() }
            .iterator()

    private fun isTrusted(chain: Array<X509Certificate>, validate: (Array<X509Certificate>) -> Unit): Boolean =
        try {
            // A bundled certificate supplies a missing link only. The
            // platform still decides trust, validity and constraints.
            validate(chain)
            true
        } catch (_: CertificateException) {
            false
        }

    // Different cross-signed paths can revisit a child. Verify each candidate edge at most once
    // per handshake, at a single time; neither failed nor accepted edges live past this search.
    private class IssuerGraph(candidates: List<X509Certificate>, private val now: Instant) {
        private val bySubject = candidates.groupBy { it.subjectX500Principal }
        private val found = mutableMapOf<X509Certificate, List<X509Certificate>>()

        fun issuers(child: X509Certificate): List<X509Certificate> = found.getOrPut(child) {
            bySubject[child.issuerX500Principal].orEmpty().filter { issuer ->
                issuer != child && issuer.basicConstraints >= 0 &&
                    permitsSigning(issuer) && validNow(issuer) &&
                    runCatching { child.verify(issuer.publicKey) }.isSuccess
            }
        }

        private fun permitsSigning(issuer: X509Certificate): Boolean =
            issuer.keyUsage?.getOrElse(KEY_CERT_SIGN_BIT) { false } != false

        private fun validNow(issuer: X509Certificate): Boolean =
            issuer.notBefore.toInstant() <= now && now <= issuer.notAfter.toInstant()
    }

    private companion object {
        const val MAX_CHAIN_LENGTH = 10
        const val MAX_CANDIDATES = 32
        const val MAX_ATTEMPTS = 64
        const val KEY_CERT_SIGN_BIT = 5
    }
}

internal val chainCompletingTrustManager: ChainCompletingTrustManager by lazy {
    ChainCompletingTrustManager()
}

internal val chainCompletingSslContext: SSLContext by lazy {
    SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(chainCompletingTrustManager), null)
    }
}
