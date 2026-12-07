package dev.junta.firmamobile.browser

/** Presentation only: never changes browser origin, TLS or certificate policy. */
internal object BrowserUserAgentPolicy {
    private val chromium = Regex("""(?:^| )Chrome/([0-9]{1,6}(?:\.[0-9]{1,6}){3})(?= |$)""")
    private const val DESKTOP_PREFIX = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)"
    private const val DESKTOP_SUFFIX = "Safari/537.36"

    fun desktop(defaultUserAgent: String): String {
        val version = chromium.findAll(defaultUserAgent).singleOrNull()?.groupValues?.get(1)
        return if (version == null || defaultUserAgent.any { Character.isISOControl(it) }) {
            defaultUserAgent
        } else {
            "$DESKTOP_PREFIX Chrome/$version $DESKTOP_SUFFIX"
        }
    }
}
