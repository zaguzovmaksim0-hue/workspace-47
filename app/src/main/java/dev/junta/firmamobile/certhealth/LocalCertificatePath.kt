package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.security.GeneralSecurityException
import java.security.SignatureException
import java.security.cert.CertPathValidator
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date

/** No discovery or alternate-path guessing: use only the supplied, bounded certificate set. */
internal fun checkChain(leaf: X509Certificate, visible: List<X509Certificate>, at: Instant): ChainHealth {
    val path = mutableListOf(leaf)
    val extent = collectPath(path, visible)
    val check = if (extent == ChainExtent.ROOT_INCLUDED) validate(path, at) else PathCheck.NOT_CHECKED
    return ChainHealth(extent, path.size, check)
}

private tailrec fun collectPath(
    path: MutableList<X509Certificate>,
    visible: List<X509Certificate>,
): ChainExtent {
    val tip = path.last()
    val parents = visible.filter { it.subjectX500Principal == tip.issuerX500Principal }
    return when {
        parents.isEmpty() -> ChainExtent.MISSING_ISSUER
        parents.size > 1 -> ChainExtent.AMBIGUOUS_ISSUER
        parents.single() == tip && path.size == 1 -> ChainExtent.SELF_ISSUED_LEAF
        parents.single() == tip -> ChainExtent.ROOT_INCLUDED
        parents.single() in path -> ChainExtent.CYCLE
        else -> {
            path += parents.single()
            collectPath(path, visible)
        }
    }
}

private fun validate(path: List<X509Certificate>, at: Instant): PathCheck = try {
    val issuers = path.drop(1)
    when {
        path.any { it.period(at).status != TimeStatus.CURRENT } -> PathCheck.INVALID_TIME
        issuers.withIndex().any { (index, issuer) -> !issuer.permitsIssuing(index) } -> PathCheck.INVALID_CA
        else -> validateAgainstIncludedRoot(path, at)
    }
} catch (_: SignatureException) {
    PathCheck.INVALID_SIGNATURE
} catch (_: GeneralSecurityException) {
    PathCheck.PKIX_REJECTED
}

private fun X509Certificate.permitsIssuing(subordinateCas: Int): Boolean =
    basicConstraints >= subordinateCas && (keyUsage?.let { it.getOrNull(KEY_CERT_SIGN) == true } ?: true)

/**
 * PKIX ordinarily excludes the anchor. Also check its time, CA constraints and self-signature.
 * Only this in-memory anchor and the supplied path are used. This is not a trust-store lookup.
 */
private fun validateAgainstIncludedRoot(path: List<X509Certificate>, at: Instant): PathCheck {
    val provider = BundledBouncyCastle.provider
    val root = path.last()
    for ((child, issuer) in path.zipWithNext()) child.verify(issuer.publicKey, provider)
    root.verify(root.publicKey, provider)
    val parameters = PKIXParameters(setOf(TrustAnchor(root, null))).apply {
        date = Date.from(at)
        isRevocationEnabled = false
    }
    val certificates = CertificateFactory.getInstance("X.509", provider).generateCertPath(path.dropLast(1))
    CertPathValidator.getInstance("PKIX", provider).validate(certificates, parameters)
    return PathCheck.LOCALLY_VALID
}

private const val KEY_CERT_SIGN = 5
