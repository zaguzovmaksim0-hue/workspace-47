package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.net.Socket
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
    fun close() { transfer?.close() }
    fun begin(url: java.net.URI, method: String) = transfer?.begin(url, method) ?: true
    fun isActive() = transfer?.isActive() ?: true
    fun isAuthorized(): Boolean =
        isActive() && (transfer == null || runCatching { provider() != null }.getOrDefault(false)) && isActive()
    fun finish() = transfer?.finish() ?: true
    fun keyManager(): X509ExtendedKeyManager? {
        val identity = (if (isActive()) provider() else null) ?: return null
        val chain = identity.chain.ifEmpty { listOf(identity.certificate) }.toTypedArray()
        return identity.withPrivateKey { key ->
            check(key.algorithm.equals(identity.certificate.publicKey.algorithm, ignoreCase = true))
            SingleIdentityKeyManager(key, chain) {
                runCatching { isActive() && provider() != null && isActive() }.getOrDefault(false)
            }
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
