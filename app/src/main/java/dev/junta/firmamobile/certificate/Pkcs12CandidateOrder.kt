package dev.junta.firmamobile.certificate

import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.security.cert.X509Certificate
import java.time.Instant

/** Prioritize eligible certificates independently of provider aliases; never authorize or hide an entry here. */
internal fun orderedPkcs12Candidates(
    keyStore: KeyStore,
    aliases: List<String>,
    at: Instant,
): List<Pair<String, Pkcs12Candidate>>? {
    val entries = aliases.mapNotNull { alias -> candidatePreview(keyStore, alias, at) }
    if (entries.isEmpty()) return null
    return entries.sortedWith(
        compareByDescending<Pkcs12Preview> { it.eligible }
            .thenByDescending { it.summary.validUntil }.thenBy { it.fingerprint }.thenBy { it.alias },
    ).distinctBy { it.fingerprint }.mapIndexed { index, entry ->
        entry.alias to Pkcs12Candidate(index + 1, entry.summary, entry.fingerprint)
    }
}

private fun candidatePreview(keyStore: KeyStore, alias: String, at: Instant): Pkcs12Preview? = try {
    val certificate = keyStore.getCertificate(alias) as? X509Certificate
    certificate?.let {
        val summary = certificateSummary(it)
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(it.encoded)
            .joinToString("") { byte -> "%02x".format(byte) }
        Pkcs12Preview(
            alias,
            summary.copy(
                ownerName = CertificateDisplayNamePolicy.sanitize(summary.ownerName),
                issuerName = CertificateDisplayNamePolicy.sanitize(summary.issuerName),
            ),
            fingerprint,
            it.permitsDocumentSigning() && at >= summary.validFrom && at <= summary.validUntil,
        )
    }
} catch (_: GeneralSecurityException) {
    null
} catch (_: ProviderException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

internal fun X509Certificate.permitsDocumentSigning(): Boolean =
    keyUsage?.let { it.getOrElse(0) { false } || it.getOrElse(1) { false } } ?: true

private class Pkcs12Preview(
    val alias: String,
    val summary: CertificateSummary,
    val fingerprint: String,
    val eligible: Boolean,
)
