package dev.junta.firmamobile.browser

/** Presentation only: never changes browser origin, TLS or certificate policy. */
internal object BrowserUserAgentPolicy {
    private val chromiumProduct = Regex("""(?:^| )Chrome/([^ ]*)""")
    private val chromiumVersion = Regex("""[0-9]{1,6}(?:\.[0-9]{1,6}){3}""")
    private val webViewMarker = Regex(""";\s*wv(?=\s*[;)])""")
    private val webViewVersionToken = Regex("""\s*Version/\d+\.\d+\s+""")
    private const val DESKTOP_PREFIX = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)"
    private const val DESKTOP_SUFFIX = "Safari/537.36"

    fun mobile(defaultUserAgent: String): String {
        val version = chromiumProduct.findAll(defaultUserAgent).map { it.groupValues[1] }
            .distinct().singleOrNull()?.takeIf(chromiumVersion::matches)
        if (version == null || defaultUserAgent.any { Character.isISOControl(it) }) {
            return defaultUserAgent
        }
        return defaultUserAgent
            .replace(webViewMarker, "")
            .replace(webViewVersionToken, " ")
            .trim()
    }

    fun desktop(defaultUserAgent: String): String {
        // Identical OEM-added product tokens are harmless; never pick between conflicting versions.
        val version = chromiumProduct.findAll(defaultUserAgent).map { it.groupValues[1] }
            .distinct().singleOrNull()?.takeIf(chromiumVersion::matches)
        return if (version == null || defaultUserAgent.any { Character.isISOControl(it) }) {
            defaultUserAgent
        } else {
            "$DESKTOP_PREFIX Chrome/$version $DESKTOP_SUFFIX"
        }
    }
}
