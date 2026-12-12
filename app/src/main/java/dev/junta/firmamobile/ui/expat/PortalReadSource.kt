package dev.junta.firmamobile.ui.expat

import android.graphics.Rect
import android.webkit.WebView
import androidx.compose.runtime.withFrameNanos
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val LOOKUP_TIMEOUT_MS = 1_500L
private const val MAX_TRANSIENT_URI = 8_192

/** Supplied only by the primary browser. The URL is used transiently by the existing profile resolver. */
internal class PortalReadSource(
    val owner: WebView,
    private val epoch: Long,
    private val profile: ProfileId,
    private val committed: (WebView, Long) -> Boolean,
    private val foreground: (WebView, Long, String) -> Boolean,
) {
    fun sameTarget(other: PortalReadSource?): Boolean = other != null && owner === other.owner &&
        epoch == other.epoch && profile == other.profile

    fun acquire(): PortalReadLease<WebView>? = try {
        val address = owner.takeIf { it.isAttachedToWindow && it.isShown && it.hasWindowFocus() }
            ?.takeIf { it.getLocalVisibleRect(Rect()) && committed(it, epoch) }?.url
        val resolution = address?.takeIf { it.length <= MAX_TRANSIENT_URI && foreground(owner, epoch, it) }?.let {
            BuiltInSiteProfiles.runtimeRegistry.resolveForProfile(profile, URI.create(it))
        }
        PortalReadLease.acquire(owner, epoch, profile, resolution, committed)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

/** Only a native button tap calls this. Wait for the dialog to relinquish window focus, not a new page. */
internal suspend fun readAfterDismissal(
    glossary: ExpatGlossary,
    tapped: PortalReadSource,
    current: () -> PortalReadSource?,
): List<Int>? = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
    do {
        withFrameNanos { }
    } while (tapped.sameTarget(current()) && !tapped.owner.hasWindowFocus())
    val initial = current()?.takeIf(tapped::sameTarget)?.acquire() ?: return@withTimeoutOrNull null
    val script = withContext(Dispatchers.Default) { glossaryLabelScript(glossary, initial.origin) }
    readKnownIds(initial, { current()?.acquire() }, glossary.entries.size) { owner, reply ->
        owner.evaluateJavascript(script, reply)
    }
}
