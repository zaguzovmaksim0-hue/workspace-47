package dev.junta.firmamobile.browser.download

import java.util.Locale

/** Defense-in-depth MIME filter that coerces known active or executable media types to
 * [FALLBACK] before SAF document creation or viewer/share intents. It does not inspect
 * or validate the underlying file bytes. */
internal object DownloadMimePolicy {
    const val FALLBACK = "application/octet-stream"
    private const val MAX_LENGTH = 127
    private const val MAX_HEADER_LENGTH = 512
    private val MEDIA_TYPE = Regex("[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*")

    private val activeTypes = setOf(
        "text/html",
        "application/xhtml+xml",
        "application/xhtml",
        "image/svg+xml",
        "image/svg",
        "text/javascript",
        "application/javascript",
        "application/x-javascript",
        "text/ecmascript",
        "application/ecmascript",
        "text/jscript",
        "text/livescript",
        "text/vbscript",
        "application/vbscript",
        "multipart/related",
        "message/rfc822",
        "application/x-webarchive",
        "text/cache-manifest",
        "application/xml-dtd",
        "text/xsl",
        "application/xslt+xml",
        "application/mathml+xml",
        "application/hta",
        "application/vnd.android.package-archive",
        "application/vnd.android.aab",
        "application/x-apk",
        "application/x-apks",
        "application/vnd.apkm",
        "application/x-dex",
        "application/java-archive",
        "application/x-java-archive",
        "application/x-java-jnlp-file",
        "application/x-msdownload",
        "application/x-msdos-program",
        "application/x-msi",
        "application/x-dosexec",
        "application/vnd.microsoft.portable-executable",
        "application/x-executable",
        "application/x-elf",
        "application/x-sharedlib",
        "application/x-mach-binary",
        "application/x-sh",
        "application/x-shellscript",
        "text/x-sh",
        "text/x-shellscript",
        "application/x-csh",
        "application/x-bat",
        "application/x-ms-shortcut",
        "application/x-powershell",
        "text/x-powershell",
        "application/x-apple-diskimage",
        "application/x-debian-package",
        "application/x-rpm",
        "application/x-chm",
        "application/vnd.ms-htmlhelp",
        "application/x-shockwave-flash",
        "application/wasm",
    )

    private val activeSubtypes = setOf(
        "xhtml+xml",
        "svg+xml",
        "javascript",
        "ecmascript",
        "x-javascript",
    )

    fun parse(value: String?): String? = value
        ?.takeIf { it.length <= MAX_HEADER_LENGTH && it.none(Char::isISOControl) }
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.length <= MAX_LENGTH && MEDIA_TYPE.matches(it) }

    fun isActive(normalizedMime: String): Boolean {
        val subtype = normalizedMime.substringAfter('/')
        return normalizedMime in activeTypes ||
            subtype in activeSubtypes ||
            subtype.endsWith("+html") ||
            subtype.endsWith("+svg")
    }

    fun safe(value: String?): String = parse(value)?.takeUnless(::isActive) ?: FALLBACK
}
