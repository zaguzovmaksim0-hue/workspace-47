package dev.junta.firmamobile.browser

import java.util.UUID

/** In-memory, view-owned authority. No navigation or saved state can grant consent. */
internal data class ThirdPartyCookieConsent(
    val ownerId: UUID,
    val epoch: Long,
    val navigationEpoch: Long = 0,
)

internal data class SessionThirdPartyCookiePolicy(
    val ownerId: UUID,
    val epoch: Long = 0,
    val enabled: Boolean = false,
    val pending: Boolean = false,
    val navigationEpoch: Long = 0,
    val closed: Boolean = false,
) {
    fun request(documentEpoch: Long = 0): SessionThirdPartyCookiePolicy =
        if (closed || enabled) this else copy(pending = true, navigationEpoch = documentEpoch)

    fun consent(): ThirdPartyCookieConsent? =
        if (pending && !closed) ThirdPartyCookieConsent(ownerId, epoch, navigationEpoch) else null

    fun confirm(
        token: ThirdPartyCookieConsent,
        currentNavigationEpoch: Long = token.navigationEpoch,
    ): SessionThirdPartyCookiePolicy =
        if (token == consent() && token.navigationEpoch == currentNavigationEpoch) {
            copy(enabled = true, pending = false)
        } else this

    fun invalidatePending(): SessionThirdPartyCookiePolicy =
        if (pending) copy(epoch = epoch + 1, pending = false) else this

    fun reset(close: Boolean = false): SessionThirdPartyCookiePolicy {
        val retireOwner = close && !closed
        return if (!enabled && !pending && !retireOwner) {
            this
        } else {
            copy(epoch = epoch + 1, enabled = false, pending = false, closed = closed || close)
        }
    }
}
