package dev.junta.firmamobile.browser

import android.webkit.ClientCertRequest
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.MessageDigest
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.util.Date
import java.util.Locale
import javax.security.auth.x500.X500Principal

internal val WEBVIEW_CLIENT_AUTH_KEY_ALGORITHMS = setOf("RSA")

internal fun hasSupportedClientAuthKeyType(request: ClientCertRequest): Boolean =
    request.keyTypes.orEmpty().any { it.uppercase(Locale.ROOT) in WEBVIEW_CLIENT_AUTH_KEY_ALGORITHMS }

internal data class ClientAuthMaterialPolicy(
    val allowedKeyAlgorithms: Set<String> = WEBVIEW_CLIENT_AUTH_KEY_ALGORITHMS,
    val requireOfferedKeyTypeMatch: Boolean = true,
    val requireDigitalSignatureKeyUsage: Boolean = true,
    val requireTlsClientAuthExtendedKeyUsage: Boolean = true,
    val allowEmptyIssuerList: Boolean = true,
)

/** User-facing reason without exception text, host, key material or certificate subject. */
internal enum class ClientCertificateProblem(val diagnostic: ClientAuthRequestDiagnostic) {
    UNSUPPORTED_KEY(ClientAuthRequestDiagnostic.REJECTED_ALGORITHM),
    KEY_NOT_REQUESTED(ClientAuthRequestDiagnostic.REJECTED_KEY_TYPE),
    EXPIRED(ClientAuthRequestDiagnostic.REJECTED_VALIDITY),
    NOT_YET_VALID(ClientAuthRequestDiagnostic.REJECTED_VALIDITY),
    UNKNOWN_VALIDITY(ClientAuthRequestDiagnostic.REJECTED_VALIDITY),
    SIGNATURE_NOT_ALLOWED(ClientAuthRequestDiagnostic.REJECTED_KEY_USAGE),
    COMMITMENT_NOT_ALLOWED(ClientAuthRequestDiagnostic.REJECTED_KEY_USAGE),
    LOGIN_NOT_ALLOWED(ClientAuthRequestDiagnostic.REJECTED_EKU),
    UNREADABLE_PURPOSE(ClientAuthRequestDiagnostic.REJECTED_EKU),
    ISSUER_NOT_ACCEPTED(ClientAuthRequestDiagnostic.REJECTED_ISSUER),
}

/** Profiles can select RSA or the supported EC family; interactive consent defaults to RSA. */
internal fun clientCertificateRejection(
    request: ClientCertRequest,
    identity: UnlockedIdentity,
    policy: ClientAuthMaterialPolicy = ClientAuthMaterialPolicy(),
    clock: Clock = Clock.systemUTC(),
): ClientAuthRequestDiagnostic? = clientCertificateProblem(request, identity, policy, clock)?.diagnostic

internal fun clientCertificateProblem(
    request: ClientCertRequest,
    identity: UnlockedIdentity,
    policy: ClientAuthMaterialPolicy = ClientAuthMaterialPolicy(),
    clock: Clock = Clock.systemUTC(),
): ClientCertificateProblem? {
    val certificate = identity.certificate
    val algorithm = certificate.publicKey.algorithm.uppercase(Locale.ROOT)
    val allowed = policy.allowedKeyAlgorithms.intersect(setOf("RSA", "EC"))
    return when {
        algorithm !in allowed -> ClientCertificateProblem.UNSUPPORTED_KEY
        policy.requireOfferedKeyTypeMatch && !offeredKeyTypeMatches(request, algorithm) ->
            ClientCertificateProblem.KEY_NOT_REQUESTED
        else -> certificateUsageRejection(certificate, policy, clock)
            ?: issuerRejection(request, identity, policy.allowEmptyIssuerList)
    }
}

private fun offeredKeyTypeMatches(request: ClientCertRequest, algorithm: String): Boolean =
    request.keyTypes.orEmpty().any { type ->
        val normalized = type.uppercase(Locale.ROOT)
        normalized == algorithm || (algorithm == "EC" && normalized == "ECDSA")
    }

private fun certificateUsageRejection(
    certificate: X509Certificate,
    policy: ClientAuthMaterialPolicy,
    clock: Clock,
): ClientCertificateProblem? {
    certificateValidityProblem(certificate, clock::instant)?.let { return it }
    val keyUsage = certificate.keyUsage
    val invalidKeyUsage = keyUsage != null && (keyUsage.isEmpty() || !keyUsage[0])
    return when {
        policy.requireDigitalSignatureKeyUsage && invalidKeyUsage -> ClientCertificateProblem.SIGNATURE_NOT_ALLOWED
        else -> extendedUsageRejection(certificate, policy.requireTlsClientAuthExtendedKeyUsage)
    }
}

/** Preserve X.509's inclusive endpoints and the provider's validity check (including other failures). */
internal fun certificateValidityProblem(
    certificate: X509Certificate,
    now: () -> Instant,
): ClientCertificateProblem? = when (
    runCatching { certificate.checkValidity(Date.from(now())) }.exceptionOrNull()
) {
    null -> null
    is CertificateExpiredException -> ClientCertificateProblem.EXPIRED
    is CertificateNotYetValidException -> ClientCertificateProblem.NOT_YET_VALID
    else -> ClientCertificateProblem.UNKNOWN_VALIDITY
}

private fun extendedUsageRejection(
    certificate: X509Certificate,
    required: Boolean,
): ClientCertificateProblem? {
    val usageResult = runCatching { certificate.extendedKeyUsage }
    val usage = usageResult.getOrNull()
    val missingClientAuth = usage != null &&
        TLS_CLIENT_AUTH_OID !in usage && ANY_EXTENDED_KEY_USAGE_OID !in usage
    return when {
        usageResult.isFailure -> ClientCertificateProblem.UNREADABLE_PURPOSE
        required && missingClientAuth -> ClientCertificateProblem.LOGIN_NOT_ALLOWED
        else -> null
    }
}

private fun issuerRejection(
    request: ClientCertRequest,
    identity: UnlockedIdentity,
    allowEmptyIssuerList: Boolean,
): ClientCertificateProblem? {
    val principals = request.principals?.toList().orEmpty()
    val acceptableIssuerDer = principals.mapNotNull { (it as? X500Principal)?.encoded }
    val accepted = when {
        principals.isEmpty() -> allowEmptyIssuerList
        acceptableIssuerDer.size != principals.size -> false
        else -> issuerMatches(identity, acceptableIssuerDer)
    }
    return if (accepted) null else ClientCertificateProblem.ISSUER_NOT_ACCEPTED
}

private fun issuerMatches(identity: UnlockedIdentity, acceptableIssuerDer: List<ByteArray>): Boolean {
    val chain = identity.chain.ifEmpty { listOf(identity.certificate) }
    return chain.any { certificate ->
        val issuer = certificate.issuerX500Principal.encoded
        acceptableIssuerDer.any { acceptable -> MessageDigest.isEqual(issuer, acceptable) }
    }
}

private const val TLS_CLIENT_AUTH_OID = "1.3.6.1.5.5.7.3.2"
private const val ANY_EXTENDED_KEY_USAGE_OID = "2.5.29.37.0"
