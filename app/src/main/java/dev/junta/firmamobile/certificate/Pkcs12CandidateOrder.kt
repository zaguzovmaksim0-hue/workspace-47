package dev.junta.firmamobile.certificate

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant

/** Prioritize eligible certificates independently of provider aliases; never authorize or hide an entry here. */
internal fun orderedPkcs12Candidates(
    keyStore: KeyStore,
    aliases: List<String>,
    at: Instant,
): List<Pair<String, Pkcs12Candidate>>? {
    val entries = aliases.map { alias ->
        val certificate = keyStore.getCertificate(alias) as? X509Certificate ?: return null
        val summary = certificateSummary(certificate)
        Pkcs12Preview(
            alias,
            summary.copy(
                ownerName = CertificateDisplayNamePolicy.sanitize(summary.ownerName),
                issuerName = CertificateDisplayNamePolicy.sanitize(summary.issuerName),
            ),
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) },
            certificate.permitsDocumentSigning() && at >= summary.validFrom && at <= summary.validUntil,
        )
    }
    return entries.sortedWith(
        compareByDescending<Pkcs12Preview> { it.eligible }
            .thenByDescending { it.summary.validUntil }.thenBy { it.fingerprint }.thenBy { it.alias },
    ).mapIndexed { index, entry ->
        entry.alias to Pkcs12Candidate(index + 1, entry.summary, entry.fingerprint)
    }
}

internal fun X509Certificate.permitsDocumentSigning(): Boolean =
    keyUsage?.let { it.getOrElse(0) { false } || it.getOrElse(1) { false } } ?: true

private class Pkcs12Preview(
    val alias: String,
    val summary: CertificateSummary,
    val fingerprint: String,
    val eligible: Boolean,
)
