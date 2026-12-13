package dev.junta.firmamobile.devicecheck

/** Four-part Chromium version. Do not retain provider names, arbitrary text or user-agent strings. */
data class WebViewVersion(
    val major: Int,
    val minor: Int = 0,
    val build: Int = 0,
    val patch: Int = 0,
) : Comparable<WebViewVersion> {
    init {
        require(major > 0 && minor >= 0 && build >= 0 && patch >= 0)
    }

    override fun compareTo(other: WebViewVersion): Int = compareValuesBy(
        this, other, WebViewVersion::major, WebViewVersion::minor, WebViewVersion::build, WebViewVersion::patch,
    )

    override fun toString(): String = "$major.$minor.$build.$patch"

    companion object {
        private const val COUNT = 4
        private const val MAX_TEXT = 43 // four positive Int widths and three dots

        /** Reject partial versions, suffixes, overflow, lookalike digits and non-canonical zero padding. */
        fun parse(versionName: String?): WebViewVersion? {
            if (versionName == null || versionName.length > MAX_TEXT) return null
            val parts = versionName.split('.')
            val numbers = parts.mapNotNull { text -> text.toIntOrNull()?.takeIf { it >= 0 && it.toString() == text } }
            return if (parts.size == COUNT && numbers.size == COUNT && numbers.first() > 0) {
                WebViewVersion(numbers[0], numbers[1], numbers[2], numbers.last())
            } else {
                null
            }
        }
    }
}

sealed interface WebViewProvider {
    data object Missing : WebViewProvider
    data object Unknown : WebViewProvider
    data class Installed(val version: WebViewVersion?) : WebViewProvider
}

enum class WebViewStatus { NO_PROVIDER, UNKNOWN, UNREADABLE_VERSION, NO_POLICY, BELOW_MINIMUM, MEETS_MINIMUM }

/** Version compatibility only. A matching version cannot guarantee a browser feature or portal behavior. */
internal fun WebViewProvider.assess(minimum: WebViewVersion?): WebViewStatus = when (this) {
    WebViewProvider.Missing -> WebViewStatus.NO_PROVIDER
    WebViewProvider.Unknown -> WebViewStatus.UNKNOWN
    is WebViewProvider.Installed -> when {
        version == null -> WebViewStatus.UNREADABLE_VERSION
        minimum == null -> WebViewStatus.NO_POLICY
        version < minimum -> WebViewStatus.BELOW_MINIMUM
        else -> WebViewStatus.MEETS_MINIMUM
    }
}
