package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant

internal enum class ReviewSuppressionReason {
    SIGNING_IN_PROGRESS,
    RECENT_SESSION_ERROR,
    USER_OPTED_OUT,
    LIFETIME_CAP_REACHED,
    INSUFFICIENT_SUCCESSFUL_SIGNATURES,
    COOLDOWN_ACTIVE,
}

internal data class ReviewPromptState(
    val successfulSignatures: Int,
    val recentSessionErrors: Int,
    val lifetimePromptCount: Int,
    val lastPromptedAt: Instant? = null,
    val isSigningInProgress: Boolean = false,
    val userOptedOut: Boolean = false,
)

internal data class ReviewPromptDecision(
    val shouldPrompt: Boolean,
    val suppressionReason: ReviewSuppressionReason? = null,
) {
    init {
        require(shouldPrompt == (suppressionReason == null)) {
            "suppressionReason must be null if and only if shouldPrompt is true."
        }
    }
}

/**
 * Ethical Google Play In-App Review trigger policy.
 *
 * A prompt is allowed ONLY when:
 * - No signing flow is currently in progress.
 * - Zero errors occurred in the current session.
 * - The user has not opted out.
 * - Lifetime prompts shown are strictly below [MAX_LIFETIME_PROMPTS] (2).
 * - At least [MIN_SUCCESSFUL_SIGNATURES] (2) signatures have succeeded.
 * - At least [COOLDOWN_PERIOD] (30 days) have elapsed since [ReviewPromptState.lastPromptedAt].
 */
internal object ReviewPromptPolicy {
    const val MIN_SUCCESSFUL_SIGNATURES: Int = 2
    const val MAX_LIFETIME_PROMPTS: Int = 2
    val COOLDOWN_PERIOD: Duration = Duration.ofDays(30)

    fun evaluate(state: ReviewPromptState, now: Instant): ReviewPromptDecision {
        if (state.isSigningInProgress) {
            return ReviewPromptDecision(false, ReviewSuppressionReason.SIGNING_IN_PROGRESS)
        }
        if (state.recentSessionErrors != 0) {
            return ReviewPromptDecision(false, ReviewSuppressionReason.RECENT_SESSION_ERROR)
        }
        if (state.userOptedOut) {
            return ReviewPromptDecision(false, ReviewSuppressionReason.USER_OPTED_OUT)
        }
        if (state.lifetimePromptCount < 0 || state.lifetimePromptCount >= MAX_LIFETIME_PROMPTS) {
            return ReviewPromptDecision(false, ReviewSuppressionReason.LIFETIME_CAP_REACHED)
        }
        if (state.successfulSignatures < MIN_SUCCESSFUL_SIGNATURES) {
            return ReviewPromptDecision(false, ReviewSuppressionReason.INSUFFICIENT_SUCCESSFUL_SIGNATURES)
        }
        val lastPromptedAt = state.lastPromptedAt
        if (lastPromptedAt != null) {
            val nextEligibleAt = lastPromptedAt.plus(COOLDOWN_PERIOD)
            if (now.isBefore(nextEligibleAt)) {
                return ReviewPromptDecision(false, ReviewSuppressionReason.COOLDOWN_ACTIVE)
            }
        }
        return ReviewPromptDecision(shouldPrompt = true, suppressionReason = null)
    }

    fun recordPromptShown(state: ReviewPromptState, shownAt: Instant): ReviewPromptState =
        state.copy(
            lifetimePromptCount = (state.lifetimePromptCount.coerceAtLeast(0)) + 1,
            lastPromptedAt = shownAt,
        )
}
