package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.TrustMode

data class BrowserTrustState(
    val epoch: Long,
    val activeProfileId: ProfileId?,
    val resolution: BrowserUrlResolution,
)

class BrowserTrustController(
    private val urlPolicy: BrowserUrlPolicy,
    private val invalidator: SensitiveFlowInvalidator,
) {
    private var state = blocked(0L)

    @Synchronized
    fun current(): BrowserTrustState = state

    @Synchronized
    fun navigate(rawUrl: String): BrowserTrustState = transition(BrowserTransitionReason.NAVIGATE) { previous, epoch ->
        val resolution = urlPolicy.resolve(rawUrl, previous.activeProfileId)
        val active = when (resolution.trustMode) {
            TrustMode.TRUSTED_SIGNING, TrustMode.TRUSTED_CLIENT_AUTH ->
                resolution.site?.profile?.profileId
            TrustMode.TRUSTED_BROWSE -> previous.activeProfileId.takeIf {
                it == resolution.site?.profile?.profileId
            }
            TrustMode.BROWSE_ONLY, TrustMode.EXTERNAL_ONLY, TrustMode.BLOCKED -> null
        }
        BrowserTrustState(epoch, active, resolution)
    }

    @Synchronized
    fun reload(): BrowserTrustState = invalidateOnly(BrowserTransitionReason.RELOAD)

    @Synchronized
    fun back(): BrowserTrustState = invalidateOnly(BrowserTransitionReason.BACK)

    @Synchronized
    fun forward(): BrowserTrustState = invalidateOnly(BrowserTransitionReason.FORWARD)

    @Synchronized
    fun switchProfile(profileId: ProfileId?): BrowserTrustState =
        transition(BrowserTransitionReason.PROFILE_SWITCH) { _, epoch ->
            require(profileId == null || urlPolicy.isActiveProfile(profileId))
            blocked(epoch)
        }

    private fun invalidateOnly(reason: BrowserTransitionReason): BrowserTrustState =
        transition(reason) { previous, epoch ->
            previous.copy(epoch = epoch, resolution = previous.resolution.copy(trustMode = TrustMode.BLOCKED))
        }

    private fun blocked(epoch: Long) =
        BrowserTrustState(epoch, null, BrowserUrlResolution(null, null, TrustMode.BLOCKED))

    private inline fun transition(
        reason: BrowserTransitionReason,
        next: (BrowserTrustState, Long) -> BrowserTrustState,
    ): BrowserTrustState {
        val previous = state
        val exhausted = previous.epoch == Long.MAX_VALUE
        val fence = blocked(if (exhausted) previous.epoch else previous.epoch + 1)
        // Revoke first: cleanup may fail or synchronously start a newer navigation.
        state = fence
        val candidate = try {
            invalidator.invalidate(reason)
            if (!exhausted && state === fence) next(previous, fence.epoch) else fence
        } catch (_: RuntimeException) {
            fence
        }
        if (state === fence) state = candidate
        return state
    }
}
