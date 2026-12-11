package dev.junta.firmamobile.signing.share

import java.util.Locale

internal object ShareSignPolicy {
    const val APP_PACKAGE_PREFIX = "dev.junta.firmamobile"
    const val MIME_PDF = "application/pdf"
    val XML_MIME_TYPES: Set<String> = setOf("application/xml", "text/xml")

    private const val CONTENT_PREFIX = "content://"
    private const val ENCODED_NULL = "%00"
    private const val PERCENT_TOKEN_LEN = 3
    private const val HEX_RADIX = 16
    private const val HEX_SHIFT = 4

    private val SINGLE_ALLOWED_MIME_TYPES: Set<String> = setOf(
        MIME_PDF,
        "application/xml",
        "text/xml",
    )
    private val MULTIPLE_ALLOWED_MIME_TYPES: Set<String> = setOf(MIME_PDF)

    fun validate(
        request: ShareSignRequest,
        limits: ShareSignLimits,
        appPackageName: String = APP_PACKAGE_PREFIX,
    ): ShareSignRejectionReason? = when {
        request.uris.isEmpty() -> ShareSignRejectionReason.EMPTY_REQUEST
        request.uris.size > limits.maxFileCount -> ShareSignRejectionReason.TOO_MANY_FILES
        request.uris.any { !isValidContentUri(it) } -> ShareSignRejectionReason.INVALID_URI_SCHEME
        request.uris.any { isInternalAuthority(it, appPackageName) } ->
            ShareSignRejectionReason.INTERNAL_AUTHORITY
        !isSupportedMimeType(request.mimeType, request.isMultiple) ->
            ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE
        request.fileSizesBytes.values.any { it <= 0L } -> ShareSignRejectionReason.INVALID_FILE_SIZE
        request.fileSizesBytes.values.any { it > limits.maxFileBytes } ->
            ShareSignRejectionReason.FILE_TOO_LARGE
        exceedsBatchCap(request.fileSizesBytes.values, limits.maxBatchBytes) ->
            ShareSignRejectionReason.BATCH_TOO_LARGE
        else -> null
    }

    fun isValidContentUri(uri: String): Boolean {
        val withinBounds = uri.isNotEmpty() && uri.length <= ShareSignAdmission.MAX_URI_CHARS
        val hasPrefix = uri.startsWith(CONTENT_PREFIX, ignoreCase = true)
        val hasSafeChars = uri.none { it == '\\' || it.isWhitespace() || Character.isISOControl(it) }
        if (!withinBounds || !hasPrefix || !hasSafeChars) return false
        val afterScheme = uri.substring(CONTENT_PREFIX.length)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
            if (it >= 0) it else afterScheme.length
        }
        val authority = afterScheme.substring(0, authorityEnd)
        val authorityValid = authority.isNotEmpty() && !authority.contains('@') && !authority.contains('%')
        val tail = afterScheme.substring(authorityEnd)
        val rawPath = tail.substringBefore('?').substringBefore('#')
        val noEncodedNull = !tail.contains(ENCODED_NULL, ignoreCase = true)
        return authorityValid && noEncodedNull && hasSafePathSegments(rawPath)
    }

    fun isInternalAuthority(
        uri: String,
        appPackageName: String = APP_PACKAGE_PREFIX,
    ): Boolean {
        if (!uri.startsWith(CONTENT_PREFIX, ignoreCase = true)) return false
        val afterScheme = uri.substring(CONTENT_PREFIX.length)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
            if (it >= 0) it else afterScheme.length
        }
        val authority = afterScheme.substring(0, authorityEnd)
            .substringAfterLast('@')
            .lowercase(Locale.ROOT)
        val pkg = appPackageName.trim().lowercase(Locale.ROOT)
        val matchesApp = pkg.isNotEmpty() && (authority == pkg || authority.startsWith("$pkg."))
        val matchesBase = authority == APP_PACKAGE_PREFIX || authority.startsWith("$APP_PACKAGE_PREFIX.")
        return matchesApp || matchesBase
    }

    fun hasSafePathSegments(rawPath: String): Boolean {
        val pass1 = percentDecode(rawPath)
        val pass2 = pass1?.let(::percentDecode)
        val rawSafe = rawPath.split('/').none { it == ".." }
        val pass1Safe = pass1 != null && isDecodedPathSafe(pass1)
        val pass2Safe = pass2 != null && isDecodedPathSafe(pass2)
        return rawSafe && pass1Safe && pass2Safe
    }

    fun normalizeMimeType(mimeType: String?): String? =
        mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }

    fun isSupportedMimeType(mimeType: String?, isMultiple: Boolean): Boolean {
        val normalized = normalizeMimeType(mimeType) ?: return false
        return if (isMultiple) {
            normalized in MULTIPLE_ALLOWED_MIME_TYPES
        } else {
            normalized in SINGLE_ALLOWED_MIME_TYPES
        }
    }

    fun exceedsBatchCap(sizes: Collection<Long>, maxBatchBytes: Long): Boolean {
        var total = 0L
        for (size in sizes) {
            if (size > maxBatchBytes - total) return true
            total += size
        }
        return false
    }

    private fun isDecodedPathSafe(decoded: String): Boolean {
        val hasSafeChars = decoded.none { it == '\\' || Character.isISOControl(it) }
        val hasSafeSegments = decoded.split('/').none { it == ".." }
        return hasSafeChars && hasSafeSegments
    }

    private fun percentDecode(input: String): String? {
        val output = StringBuilder(input.length)
        var index = 0
        while (index < input.length) {
            val ch = input[index]
            if (ch == '%') {
                val decoded = decodeHexByte(input, index)
                if (decoded < 0) return null
                output.append(decoded.toChar())
                index += PERCENT_TOKEN_LEN
            } else {
                output.append(ch)
                index += 1
            }
        }
        return output.toString()
    }

    private fun decodeHexByte(input: String, offset: Int): Int {
        val inBounds = offset + PERCENT_TOKEN_LEN <= input.length
        val hi = if (inBounds) Character.digit(input[offset + 1], HEX_RADIX) else -1
        val lo = if (inBounds) Character.digit(input[offset + 2], HEX_RADIX) else -1
        return if (hi >= 0 && lo >= 0) (hi shl HEX_SHIFT) or lo else -1
    }
}
