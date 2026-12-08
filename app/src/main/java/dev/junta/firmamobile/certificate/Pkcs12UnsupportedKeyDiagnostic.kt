package dev.junta.firmamobile.certificate

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import org.bouncycastle.pkcs.PKCS12PfxPdu

/**
 * Some platform providers cannot even decode a key on a disallowed named curve.
 * The bundled provider is only a negative diagnostic: it can never unlock a key,
 * bypass the platform password check, or turn a failed import into a success.
 */
internal fun provesUnsupportedKey(
    bytes: ByteArray,
    password: CharArray,
    originalError: CertificateErrorCode,
): Boolean {
    if (originalError !in PKCS12_PROVIDER_FAILURES || invalidPkcs12Envelope(bytes)) return false
    return try {
        if (PKCS12PfxPdu(bytes).hasMac()) {
            val store = KeyStore.getInstance("PKCS12", BundledBouncyCastle.provider)
            store.load(ByteArrayInputStream(bytes), password)
            val alias = privateKeyAliases(store)?.singleOrNull()
            alias != null && isUnsupportedEntry(store, alias, password)
        } else false
    } catch (_: Exception) {
        false
    }
}

private fun isUnsupportedEntry(store: KeyStore, alias: String, password: CharArray): Boolean {
    val key = store.getKey(alias, password) as? PrivateKey
    val certificate = store.getCertificate(alias) as? X509Certificate
    return key != null && certificate != null && keyMatchAlgorithm(key, certificate) == null
}

private val PKCS12_PROVIDER_FAILURES = setOf(
    CertificateErrorCode.INVALID_PASSWORD_OR_FILE,
    CertificateErrorCode.INVALID_PKCS12_FILE,
    CertificateErrorCode.INVALID_PASSWORD,
    CertificateErrorCode.UNSUPPORTED_PKCS12_ENCRYPTION,
)
