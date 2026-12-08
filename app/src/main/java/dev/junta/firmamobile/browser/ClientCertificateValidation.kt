package dev.junta.firmamobile.browser

import android.webkit.ClientCertRequest
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Clock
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

/** Profiles can select RSA or the supported EC family; interactive consent defaults to RSA. */
internal fun clientCertificateRejection(
    request: ClientCertRequest,
    identity: UnlockedIdentity,
    policy: ClientAuthMaterialPolicy = ClientAuthMaterialPolicy(),
    clock: Clock = Clock.systemUTC(),
): ClientAuthRequestDiagnostic? {
    val certificate = identity.certificate
    val algorithm = certificate.publicKey.algorithm.uppercase(Locale.ROOT)
    val allowed = policy.allowedKeyAlgorithms.intersect(setOf("RSA", "EC"))
    return when {
        algorithm !in allowed -> ClientAuthRequestDiagnostic.REJECTED_ALGORITHM
        policy.requireOfferedKeyTypeMatch && !offeredKeyTypeMatches(request, algorithm) ->
            ClientAuthRequestDiagnostic.REJECTED_KEY_TYPE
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
): ClientAuthRequestDiagnostic? {
    val validity = runCatching { certificate.checkValidity(Date.from(clock.instant())) }
    val keyUsage = if (validity.isSuccess) certificate.keyUsage else null
    val invalidKeyUsage = keyUsage != null && (keyUsage.isEmpty() || !keyUsage[0])
    return when {
        validity.isFailure -> ClientAuthRequestDiagnostic.REJECTED_VALIDITY
        policy.requireDigitalSignatureKeyUsage && invalidKeyUsage -> ClientAuthRequestDiagnostic.REJECTED_KEY_USAGE
        else -> extendedUsageRejection(certificate, policy.requireTlsClientAuthExtendedKeyUsage)
    }
}

private fun extendedUsageRejection(
    certificate: X509Certificate,
    required: Boolean,
): ClientAuthRequestDiagnostic? {
    val usageResult = runCatching { certificate.extendedKeyUsage }
    val usage = usageResult.getOrNull()
    val missingClientAuth = usage != null &&
        TLS_CLIENT_AUTH_OID !in usage && ANY_EXTENDED_KEY_USAGE_OID !in usage
    return if (usageResult.isFailure || (required && missingClientAuth)) {
        ClientAuthRequestDiagnostic.REJECTED_EKU
    } else null
}

private fun issuerRejection(
    request: ClientCertRequest,
    identity: UnlockedIdentity,
    allowEmptyIssuerList: Boolean,
): ClientAuthRequestDiagnostic? {
    val principals = request.principals?.toList().orEmpty()
    val acceptableIssuerDer = principals.mapNotNull { (it as? X500Principal)?.encoded }
    val accepted = when {
        principals.isEmpty() -> allowEmptyIssuerList
        acceptableIssuerDer.size != principals.size -> false
        else -> issuerMatches(identity, acceptableIssuerDer)
    }
    return if (accepted) null else ClientAuthRequestDiagnostic.REJECTED_ISSUER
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
