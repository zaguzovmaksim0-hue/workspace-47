package dev.junta.firmamobile.ui.polish

/** Lifecycle phase of the dark-mode anti-flash cover rendered above the WebView. */
enum class AntiFlashCoverPhase {
    /** Cover is completely hidden and does not obscure the WebView. */
    HIDDEN,

    /** Cover is fully opaque to mask white-background flashes during navigation start. */
    OPAQUE,

    /** Cover is fading out smoothly after visual commit or safety timeout. */
    FADING_OUT,
}

/** Immutable UI snapshot produced by [DarkWebViewAntiFlashPolicy]. */
data class AntiFlashCoverState(
    val phase: AntiFlashCoverPhase = AntiFlashCoverPhase.HIDDEN,
    val darkModeEnabled: Boolean = false,
    val navigationId: Long = 0L,
    val activeUrl: String? = null,
    val revealedByTimeout: Boolean = false,
    val timeoutDeadlineMs: Long? = null,
    val fadeOutDurationMs: Long = DarkWebViewAntiFlashPolicy.DEFAULT_FADE_OUT_DURATION_MS,
) {
    /** True whenever the cover should remain composed above the WebView. */
    val isCoverVisible: Boolean
        get() = phase != AntiFlashCoverPhase.HIDDEN

    /** True while the cover must remain fully opaque. */
    val isOpaque: Boolean
        get() = phase == AntiFlashCoverPhase.OPAQUE

    /** Target alpha for the surface-colored overlay (1f while opaque, 0f otherwise). */
    val targetAlpha: Float
        get() = if (phase == AntiFlashCoverPhase.OPAQUE) 1f else 0f
}

/**
 * Pure Kotlin state machine controlling a surface-colored cover over WebView.
 *
 * In dark mode, legacy Spanish e-gov pages often paint a blinding white canvas between
 * `onPageStarted` and the first visual commit. This policy keeps the cover opaque on
 * navigation start and fades it out cleanly on `onPageCommitVisible` (or after a bounded
 * safety timeout so the WebView can never remain permanently obscured).
 *
 * In light mode, the cover stays [AntiFlashCoverPhase.HIDDEN] throughout navigation.
 */
class DarkWebViewAntiFlashPolicy(
    darkModeEnabled: Boolean = false,
    val safetyTimeoutMs: Long = DEFAULT_SAFETY_TIMEOUT_MS,
    val fadeOutDurationMs: Long = DEFAULT_FADE_OUT_DURATION_MS,
) {
    init {
        require(safetyTimeoutMs > 0L) { "safetyTimeoutMs must be positive" }
        require(fadeOutDurationMs >= 0L) { "fadeOutDurationMs must be non-negative" }
    }

    var state: AntiFlashCoverState = AntiFlashCoverState(
        darkModeEnabled = darkModeEnabled,
        fadeOutDurationMs = fadeOutDurationMs,
    )
        private set

    /**
     * Updates the current theme polarity. Switching to light mode immediately clears any
     * active dark-mode cover; switching to dark mode takes effect on the next navigation.
     */
    fun setDarkMode(enabled: Boolean): AntiFlashCoverState {
        if (state.darkModeEnabled == enabled) return state
        state = if (enabled) {
            state.copy(darkModeEnabled = true)
        } else {
            state.copy(
                phase = AntiFlashCoverPhase.HIDDEN,
                darkModeEnabled = false,
                revealedByTimeout = false,
                timeoutDeadlineMs = null,
            )
        }
        return state
    }

    /**
     * Signals `WebViewClient.onPageStarted`. Advances [AntiFlashCoverState.navigationId] so
     * callbacks from superseded navigations are ignored.
     */
    fun onPageStarted(
        url: String?,
        nowMs: Long,
    ): AntiFlashCoverState {
        val nextNavigationId = state.navigationId + 1L
        state = if (state.darkModeEnabled) {
            state.copy(
                phase = AntiFlashCoverPhase.OPAQUE,
                navigationId = nextNavigationId,
                activeUrl = url,
                revealedByTimeout = false,
                timeoutDeadlineMs = nowMs + safetyTimeoutMs,
            )
        } else {
            state.copy(
                phase = AntiFlashCoverPhase.HIDDEN,
                navigationId = nextNavigationId,
                activeUrl = url,
                revealedByTimeout = false,
                timeoutDeadlineMs = null,
            )
        }
        return state
    }

    /**
     * Signals `WebViewClient.onPageCommitVisible` for the given [navigationId].
     * Enforces active navigation generation matching so delayed visual commits from earlier
     * navigations (including reloads of the same URL) cannot dismiss a newer opaque cover.
     */
    fun onPageCommitVisible(
        url: String? = null,
        navigationId: Long = state.navigationId,
    ): AntiFlashCoverState = revealIfActiveNavigation(url = url, navigationId = navigationId)

    /**
     * Secondary fallback for `WebViewClient.onPageFinished` if `onPageCommitVisible` was not
     * delivered (for example on custom error pages or aborted sub-navigations).
     * Enforces active navigation generation matching identically to [onPageCommitVisible] so a
     * delayed `onPageFinished` from a superseded navigation (even for the same URL) is ignored.
     */
    fun onPageFinished(
        url: String? = null,
        navigationId: Long = state.navigationId,
    ): AntiFlashCoverState = revealIfActiveNavigation(url = url, navigationId = navigationId)

    /**
     * Evaluates the safety timeout at [nowMs] for [navigationId]. Reveals the WebView if the
     * cover is still opaque at or after [AntiFlashCoverState.timeoutDeadlineMs].
     */
    fun onSafetyTimeout(
        nowMs: Long,
        navigationId: Long = state.navigationId,
    ): AntiFlashCoverState {
        val deadline = state.timeoutDeadlineMs
        val shouldReveal = isActiveNavigation(navigationId) &&
            deadline != null &&
            state.phase == AntiFlashCoverPhase.OPAQUE &&
            nowMs >= deadline
        return if (shouldReveal) beginReveal(url = null, byTimeout = true) else state
    }

    /**
     * Signals that the UI fade-out animation finished for [navigationId].
     * Stale completions from an earlier navigation never hide a newer opaque cover.
     */
    fun onFadeOutCompleted(navigationId: Long = state.navigationId): AntiFlashCoverState {
        if (isActiveNavigation(navigationId) && state.phase == AntiFlashCoverPhase.FADING_OUT) {
            state = state.copy(phase = AntiFlashCoverPhase.HIDDEN)
        }
        return state
    }

    /** Resets the cover to [AntiFlashCoverPhase.HIDDEN] and invalidates in-flight callbacks. */
    fun reset(): AntiFlashCoverState {
        state = state.copy(
            phase = AntiFlashCoverPhase.HIDDEN,
            navigationId = state.navigationId + 1L,
            activeUrl = null,
            revealedByTimeout = false,
            timeoutDeadlineMs = null,
        )
        return state
    }

    private fun isActiveNavigation(navigationId: Long): Boolean =
        navigationId > 0L && navigationId == state.navigationId

    private fun revealIfActiveNavigation(
        url: String?,
        navigationId: Long,
    ): AntiFlashCoverState =
        if (isActiveNavigation(navigationId) && state.phase == AntiFlashCoverPhase.OPAQUE) {
            beginReveal(url = url, byTimeout = false)
        } else {
            state
        }

    private fun beginReveal(
        url: String?,
        byTimeout: Boolean,
    ): AntiFlashCoverState {
        val nextPhase = if (fadeOutDurationMs == 0L) {
            AntiFlashCoverPhase.HIDDEN
        } else {
            AntiFlashCoverPhase.FADING_OUT
        }
        state = state.copy(
            phase = nextPhase,
            activeUrl = url ?: state.activeUrl,
            revealedByTimeout = byTimeout,
            timeoutDeadlineMs = null,
        )
        return state
    }

    companion object {
        const val DEFAULT_SAFETY_TIMEOUT_MS = 1_800L
        const val DEFAULT_FADE_OUT_DURATION_MS = 180L
    }
}
