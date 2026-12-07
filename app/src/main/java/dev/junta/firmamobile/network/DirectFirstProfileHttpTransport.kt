package dev.junta.firmamobile.network

import dev.junta.firmamobile.profile.ProfileId
import java.net.URI

/**
 * Executes the original one-shot request directly first. A single tunnel
 * attempt is permitted only for the exact approved profile/endpoint tuple and
 * only when the direct failure proves that no HTTP request bytes could have
 * started.
 */
internal class DirectFirstProfileHttpTransport(
    private val profileId: ProfileId,
    private val endpoint: URI,
    private val policy: SecureTunnelPolicy,
    private val direct: ProfileHttpTransport,
    private val tunnel: ProfileHttpTransport?,
    private val observer: TunnelRouteObserver,
    private val monotonicNanos: () -> Long = System::nanoTime,
) : ProfileHttpTransport {
    override fun post(
        request: ProfileHttpRequest,
        cancellation: ProfileHttpCancellation,
    ): ProfileHttpResult {
        val retry = try {
            retryCopyIfEligible(request, cancellation)
        } catch (_: IllegalStateException) {
            return uncertainFailure()
        }

        return retry.use {
            val directResult = try {
                direct.post(request, cancellation)
            } catch (_: Exception) {
                return@use uncertainFailure()
            }
            if (directResult !is ProfileHttpResult.Failure) {
                return@use directResult
            }

            val normalizedDirect = normalizeDirectFailure(directResult)
            if (retry == null || !directResult.mayUseFallback()) {
                return@use normalizedDirect
            }

            emit(
                request.requestId,
                TunnelRouteEvent(
                    route = ProfileHttpRoute.DIRECT,
                    stage = TunnelRouteStage.DIRECT_FAILED_PRE_HTTP,
                    phase = directResult.detail.phase,
                    resultCode = ProfileHttpFailure.DIRECT_CONNECT_UNAVAILABLE,
                ),
            )
            if (!cancellation.bindRouteFallback()) {
                return@use normalizedDirect
            }

            val tunnelStartedAt = monotonicNanosOrNull()
            emit(
                request.requestId,
                TunnelRouteEvent(
                    route = ProfileHttpRoute.SECURE_TUNNEL,
                    stage = TunnelRouteStage.TUNNEL_CONNECTING,
                ),
            )
            val tunnelResult = try {
                requireNotNull(tunnel).post(retry, cancellation)
            } catch (_: Exception) {
                uncertainFailure()
            }

            when (tunnelResult) {
                is ProfileHttpResult.Success -> {
                    emit(
                        request.requestId,
                        TunnelRouteEvent(
                            route = ProfileHttpRoute.SECURE_TUNNEL,
                            stage = TunnelRouteStage.TUNNEL_ESTABLISHED,
                            durationBucket = durationBucketSince(tunnelStartedAt),
                        ),
                    )
                    tunnelResult
                }
                is ProfileHttpResult.Failure -> {
                    val normalizedTunnel = normalizeTunnelFailure(tunnelResult)
                    emit(
                        request.requestId,
                        TunnelRouteEvent(
                            route = ProfileHttpRoute.SECURE_TUNNEL,
                            stage = TunnelRouteStage.TUNNEL_FAILED,
                            phase = normalizedTunnel.detail.phase,
                            resultCode = normalizedTunnel.code,
                            durationBucket = durationBucketSince(tunnelStartedAt),
                        ),
                    )
                    normalizedTunnel
                }
            }
        }
    }

    /** The only snapshot is for an eligible replay; direct-only calls still reject a closed one-shot body. */
    private fun retryCopyIfEligible(
        request: ProfileHttpRequest,
        cancellation: ProfileHttpCancellation,
    ): ProfileHttpRequest? {
        val eligible = tunnel != null && !cancellation.isCancelled() && request.encodedQuery == null &&
            request.url.uri.toASCIIString() == endpoint.toASCIIString() && policy.allows(profileId, endpoint)
        return if (eligible) request.duplicateForRetry() else request.withBody { null }
    }

    private fun ProfileHttpResult.Failure.mayUseFallback(): Boolean =
        code == ProfileHttpFailure.NETWORK_ERROR && provenPreWrite

    /** Even an interim HTTP status is positive evidence of a write, regardless of earlier phase metadata. */
    private val ProfileHttpResult.Failure.provenPreWrite: Boolean
        get() = httpStatusCode == null && detail.safeForRouteFallback

    private fun normalizeDirectFailure(
        failure: ProfileHttpResult.Failure,
    ): ProfileHttpResult.Failure = when {
        failure.code != ProfileHttpFailure.NETWORK_ERROR -> failure
        failure.provenPreWrite -> failure.withCode(ProfileHttpFailure.DIRECT_CONNECT_UNAVAILABLE)
        else -> failure.withCode(ProfileHttpFailure.NETWORK_RESULT_UNCERTAIN)
    }

    private fun normalizeTunnelFailure(
        failure: ProfileHttpResult.Failure,
    ): ProfileHttpResult.Failure = when {
        failure.code in TUNNEL_ROUTE_FAILURES && !failure.provenPreWrite ->
            failure.withCode(ProfileHttpFailure.NETWORK_RESULT_UNCERTAIN)
        failure.code == ProfileHttpFailure.NETWORK_ERROR ->
            failure.withCode(ProfileHttpFailure.TUNNEL_CONNECT_UNAVAILABLE)
        else -> failure
    }

    private fun ProfileHttpResult.Failure.withCode(code: ProfileHttpFailure): ProfileHttpResult.Failure {
        val normalized = if (httpStatusCode == null) {
            detail.copy(code = code)
        } else {
            ProfileHttpFailureDetail(code, ProfileHttpFailurePhase.READ_AFTER_HTTP_WRITE, httpWriteStarted = true)
        }
        return ProfileHttpResult.Failure(normalized, httpStatusCode)
    }

    private fun uncertainFailure(): ProfileHttpResult.Failure = ProfileHttpResult.Failure(
        ProfileHttpFailureDetail(
            code = ProfileHttpFailure.NETWORK_RESULT_UNCERTAIN,
            phase = ProfileHttpFailurePhase.UNKNOWN,
            httpWriteStarted = true,
        ),
    )

    private fun monotonicNanosOrNull(): Long? = runCatching(monotonicNanos).getOrNull()

    private fun durationBucketSince(startedAt: Long?): TunnelRouteDurationBucket {
        val finishedAt = monotonicNanosOrNull()
        if (startedAt == null || finishedAt == null || finishedAt < startedAt) {
            return TunnelRouteDurationBucket.NOT_AVAILABLE
        }
        return TunnelRouteDurationBucket.fromElapsedNanos(finishedAt - startedAt)
    }

    private fun emit(requestId: java.util.UUID, event: TunnelRouteEvent) {
        runCatching { observer.onEvent(requestId, event) }
    }

    private companion object {
        val TUNNEL_ROUTE_FAILURES = setOf(
            ProfileHttpFailure.NETWORK_ERROR,
            ProfileHttpFailure.TUNNEL_AUTH_UNAVAILABLE,
            ProfileHttpFailure.TUNNEL_CONNECT_UNAVAILABLE,
            ProfileHttpFailure.UPSTREAM_CONNECT_UNAVAILABLE,
        )
    }
}
