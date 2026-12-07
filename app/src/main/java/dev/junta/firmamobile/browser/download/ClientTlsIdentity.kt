package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.net.Socket
import java.net.URI
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/** The unlocked certificate of the dedicated certificate session, offered only
 * to the exact host that requested it. It is read when the request is made, so
 * a locked session fails instead of using a stale key. */
internal class ClientTlsIdentity(
    host: String,
    val port: Int = DOWNLOAD_HTTPS_PORT,
    internal val transfer: DownloadTransferAuthorization? = null,
    private val provider: () -> UnlockedIdentity?,
) {
    val host: String = host.lowercase(Locale.ROOT)
    fun appliesTo(candidate: String, candidatePort: Int = DOWNLOAD_HTTPS_PORT) =
        candidate.lowercase(Locale.ROOT) == host && candidatePort == port
    private sealed interface Claim {
        data object Unused : Claim
        data object Reserved : Claim
        class Bound(val certificate: X509Certificate) : Claim
        data object Closed : Claim
    }

    @Volatile private var claim: Claim = Claim.Unused

    fun close() {
        synchronized(this) { claim = Claim.Closed }
        transfer?.close()
    }

    /** Consume the reservation. Transport authorization also requires a live, bound identity. */
    @Synchronized fun begin(url: URI, method: String): Boolean {
        val port = if (url.port < 0) DOWNLOAD_HTTPS_PORT else url.port
        val scoped = url.scheme.equals("https", ignoreCase = true) && url.host?.let { appliesTo(it, port) } == true
        val accepted = scoped && claim == Claim.Unused && transfer?.begin(url, method) != false
        if (accepted) claim = Claim.Reserved
        return accepted
    }

    fun isActive(): Boolean = when (claim) {
        Claim.Reserved, is Claim.Bound -> transfer?.isActive() != false
        Claim.Unused, Claim.Closed -> false
    }

    fun isAuthorized(): Boolean = currentIdentity() != null

    /** Validate on every credential read without holding our monitor while calling into the session. */
    private fun currentIdentity(): UnlockedIdentity? {
        if (!isActive()) return null
        val identity = runCatching(provider).getOrNull()
        val accepted = identity?.let { bind(it.certificate) } == true && isActive()
        if (!accepted) close()
        return identity.takeIf { accepted }
    }

    @Synchronized private fun bind(certificate: X509Certificate): Boolean = when (val current = claim) {
        Claim.Reserved -> { claim = Claim.Bound(certificate); true }
        is Claim.Bound -> current.certificate == certificate
        Claim.Unused, Claim.Closed -> false
    }

    fun finish(): Boolean {
        val authorized = isAuthorized()
        val owned = synchronized(this) {
            (claim is Claim.Bound).also { claim = Claim.Closed }
        }
        return authorized && owned && transfer?.finish() != false
    }

    fun keyManager(): X509ExtendedKeyManager? {
        val identity = currentIdentity() ?: return null
        val certificate = identity.certificate
        val chain = identity.chain.ifEmpty { listOf(certificate) }.toTypedArray()
        return identity.withPrivateKey { key ->
            check(key.algorithm.equals(identity.certificate.publicKey.algorithm, ignoreCase = true))
            SingleIdentityKeyManager(key, chain, ::isAuthorized)
        }
    }
}

private class SingleIdentityKeyManager(
    private val key: PrivateKey,
    private val chain: Array<X509Certificate>,
    private val isActive: () -> Boolean,
) : X509ExtendedKeyManager() {
    private fun alias(keyTypes: Array<out String>?) =
        ALIAS.takeIf {
            isActive() && (keyTypes == null || keyTypes.any { it.equals(key.algorithm, ignoreCase = true) })
        }
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias(keyType)
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias(keyType)
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) =
        alias(keyType?.let { arrayOf(it) })?.let { arrayOf(it) }
    override fun getCertificateChain(alias: String?) = if (alias == ALIAS && isActive()) chain.clone() else null
    override fun getPrivateKey(alias: String?) = if (alias == ALIAS && isActive()) key else null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    private companion object { const val ALIAS = "firma-mobile-client" }
}
