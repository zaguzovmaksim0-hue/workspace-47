package dev.junta.firmamobile.ui.expat

import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.ProfileActivation
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.ResolvedSiteProfile
import dev.junta.firmamobile.profile.TrustMode
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal const val MAX_PAGE_TERMS = 16

// At most 3 decimal digits and one delimiter per term, plus the opening bracket.
private const val MAX_WIRE_CHARS = 1 + MAX_PAGE_TERMS * 4
private val idArray = Regex("\\[(?:[1-9][0-9]{0,2}(?:,[1-9][0-9]{0,2})*)?\\]")

/** Renderer output is untrusted. Never keep strings, partial lists, unknown IDs or duplicate IDs. */
internal fun decodePageIds(wire: String?, count: Int): List<Int>? {
    if (wire == null || wire.length > MAX_WIRE_CHARS || !idArray.matches(wire)) return null
    val ids = wire.substring(1, wire.lastIndex).split(',').filter(String::isNotEmpty).map(String::toInt)
    return ids.takeIf { it.size <= MAX_PAGE_TERMS && it.distinct().size == it.size && it.all { id -> id in 1..count } }
}

private val allowedModes = setOf(TrustMode.TRUSTED_BROWSE, TrustMode.TRUSTED_SIGNING, TrustMode.BROWSE_ONLY)

private fun ResolvedSiteProfile.canExplain(active: ProfileId?): Boolean =
    profile.profileId == active && origin in profile.initiatorOrigins && trustMode in allowedModes &&
        profile.activation != ProfileActivation.DISABLED &&
        profile.compatibilityStatus != CompatibilityStatus.UNSUPPORTED

/** Transient capability, not a URL, page identifier or stored trust decision. */
internal class PortalReadLease<Owner : Any> private constructor(
    val owner: Owner,
    val origin: ExactOrigin,
    private val epoch: Long,
    private val profile: ProfileId,
) {
    fun matches(now: PortalReadLease<Owner>?): Boolean = now != null && owner === now.owner &&
        epoch == now.epoch && origin == now.origin && profile == now.profile

    companion object {
        fun <Owner : Any> acquire(
            owner: Owner?,
            epoch: Long,
            active: ProfileId?,
            resolution: ResolvedSiteProfile?,
            committed: (Owner, Long) -> Boolean,
        ): PortalReadLease<Owner>? {
            if (owner == null || epoch < 0 || resolution == null) return null
            return if (resolution.canExplain(active) && committed(owner, epoch)) {
                PortalReadLease(owner, resolution.origin, epoch, resolution.profile.profileId)
            } else null
        }
    }
}

/** Invoked on the UI thread, like the WebView result callback. Cancellation does not retry a read. */
internal suspend fun <Owner : Any> readKnownIds(
    initial: PortalReadLease<Owner>,
    current: () -> PortalReadLease<Owner>?,
    count: Int,
    evaluate: (Owner, (String?) -> Unit) -> Unit,
): List<Int>? = suspendCancellableCoroutine { pending ->
    if (pending.isActive && initial.matches(current())) {
        try {
            evaluate(initial.owner) { wire ->
                if (pending.isActive) {
                    val ids = if (initial.matches(current())) decodePageIds(wire, count) else null
                    pending.resume(ids)
                }
            }
        } catch (_: IllegalStateException) {
            if (pending.isActive) pending.resume(null)
        }
    } else if (pending.isActive) {
        pending.resume(null)
    }
}
