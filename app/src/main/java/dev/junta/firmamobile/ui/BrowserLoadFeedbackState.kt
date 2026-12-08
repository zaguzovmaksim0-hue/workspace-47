package dev.junta.firmamobile.ui

internal const val SLOW_LOAD_HINT_DELAY_MS = 8_000L

/**
 * Presentation ownership is independent of certificate epochs. Only an admitted
 * attempt or an observed document start can start loading; progress percentages
 * have no attempt identity and cannot settle or revive it.
 */
internal data class BrowserLoadFeedbackState(
    val token: Long = 0L,
    val pending: Boolean = false,
    val slow: Boolean = false,
    val retryUrl: String? = null,
    val awaitingStart: Boolean = false,
    val failedRetryUrl: String? = null,
    val ownerEpoch: Long? = null,
    val observationRevision: Long = 0L,
    val recovery: PortalRecoveryFeedback? = null,
) {
    fun begin(
        retryUrl: String? = null,
        ownerEpoch: Long? = this.ownerEpoch,
    ): BrowserLoadFeedbackState = BrowserLoadFeedbackState(
        token = Math.incrementExact(token),
        observationRevision = Math.incrementExact(observationRevision),
        pending = true,
        retryUrl = retryUrl,
        awaitingStart = true,
        ownerEpoch = ownerEpoch,
    )

    fun started(retryGetUrl: String? = retryUrl): BrowserLoadFeedbackState =
        if (pending && awaitingStart) copy(awaitingStart = false, retryUrl = retryGetUrl)
        else begin(retryGetUrl).copy(awaitingStart = false)

    fun redirect(retryUrl: String?): BrowserLoadFeedbackState =
        if (pending) copy(
            retryUrl = retryUrl, awaitingStart = true,
            observationRevision = Math.incrementExact(observationRevision), recovery = null,
        ) else begin(retryUrl)

    fun timeout(expected: Long): BrowserLoadFeedbackState =
        if (pending && expected == token) copy(slow = true) else this

    // Only the active owner may replay a confirmed GET, never a retired ticket.
    fun fail(
        expected: Long = token,
        failedRetryUrl: String? = retryUrl,
        expectedRevision: Long = observationRevision,
    ): BrowserLoadFeedbackState =
        if (expected == token && expectedRevision == observationRevision) {
            settle(expected).copy(failedRetryUrl = failedRetryUrl, ownerEpoch = ownerEpoch)
        } else this

    fun retryTarget(epoch: Long): String? =
        if (ownerEpoch == epoch) retryUrl ?: failedRetryUrl else null

    fun retire(expected: Long = token): BrowserLoadFeedbackState =
        if (expected == token) BrowserLoadFeedbackState(
            token = Math.incrementExact(token), observationRevision = Math.incrementExact(observationRevision),
        ) else this

    fun settle(expected: Long = token): BrowserLoadFeedbackState =
        if (expected == token) BrowserLoadFeedbackState(
            token = token, observationRevision = observationRevision,
        ) else this
}

/** A delayed observation must not offer advice for a replacement page in the same epoch. */
internal fun BrowserLoadFeedbackState.recoveryFor(
    expectedRevision: Long,
    epoch: Long,
    requestMethod: String?,
    status: Int? = null,
    network: PortalNetworkCondition = PortalNetworkCondition.NONE,
): PortalRecoveryFeedback? {
    if (expectedRevision != observationRevision || ownerEpoch != epoch) return null
    val condition = if (network == PortalNetworkCondition.NONE && pending && slow) {
        PortalNetworkCondition.SLOW
    } else network
    return PortalErrorRecoveryPolicy.resolve(status, condition, requestMethod, retryTarget(epoch))
}
