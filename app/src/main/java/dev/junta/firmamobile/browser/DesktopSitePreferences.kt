package dev.junta.firmamobile.browser

import android.content.Context
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId

/** Browser presentation only; never stores addresses or navigation state. */
internal class DesktopSitePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "desktop_site_v1",
        Context.MODE_PRIVATE,
    )

    fun initialMode(profileId: ProfileId?, inheritedPopupMode: Boolean? = null): Boolean =
        inheritedPopupMode ?: knownKey(profileId)?.let { preferences.getBoolean(it, false) } ?: false

    fun rememberMode(profileId: ProfileId?, enabled: Boolean, isPopup: Boolean = false) {
        if (isPopup) return
        knownKey(profileId)?.let { preferences.edit().putBoolean(it, enabled).apply() }
    }

    private fun knownKey(profileId: ProfileId?): String? =
        profileId?.takeIf { BuiltInSiteProfiles.runtimeRegistry.profile(it) != null }?.value
}
