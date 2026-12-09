package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val BROWSER_TOOLBAR_TAG = "browser_toolbar"
internal const val BROWSER_ADDRESS_LABEL_TAG = "browser_address_label"
internal const val BROWSER_BOTTOM_BAR_TAG = "browser_bottom_bar"
internal const val BROWSER_CONTENT_TAG = "browser_content"

object BrowserAddressPresentation {
    /** The right-hand site identity must not disappear behind an ellipsized, untrusted subdomain. */
    fun hostOf(url: String, unavailableAddress: String): String =
        exactHostOf(url)?.let(::siteFirst) ?: unavailableAddress

    /** A DNS identity, not the toolbar's composite public-suffix presentation. */
    internal fun exactHostOf(url: String): String? =
        PublicBrowserAddress.parseNavigation(url)?.host?.lowercase(Locale.ROOT)

    /** A consent names the exact destination, never a path, query or composite toolbar label. */
    internal fun hostForConfirmation(value: String): String? =
        ConsentDisplayText.host(value) ?: exactHostOf(value)

    private fun siteFirst(host: String): String? {
        if (host.count { it == '.' } < 2) return host
        // Use the actual public suffix list (including private suffixes), not "the last two labels".
        return try {
            val site = "https://$host/".toHttpUrl().topPrivateDomain()
            // A single conventional www label already identifies the site, and the details sheet also uses this text.
            if (site == null || site == host || host == "www.$site") host else "$site · $host"
        } catch (_: IllegalStateException) {
            // If the suffix list could not be loaded, do not promote a guessed domain to the toolbar.
            null
        }
    }
}
