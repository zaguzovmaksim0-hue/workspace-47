package dev.junta.firmamobile.signing.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat

/**
 * Pure parser that extracts a bounded [ShareSignRequest] from an untrusted Android
 * ACTION_SEND or ACTION_SEND_MULTIPLE Intent without trusting arbitrary extras.
 */
object ShareSignIntentParser {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private const val MAX_SOURCE_LABEL_CHARS = 128

    /**
     * Parses an Android [Intent] into a [ShareSignRequest], or returns null when the action is
     * unsupported or no URIs are present. Validation of URI schemes, MIME types, batch caps, and
     * byte limits is enforced downstream by [ShareSignAdmission].
     */
    fun parse(
        intent: Intent?,
        contentResolver: ContentResolver? = null,
        sourceLabel: String? = null,
        maxCaptureCount: Int = ShareSignAdmission.DEFAULT_MAX_FILE_COUNT + 1,
    ): ShareSignRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE) return null

        val cap = maxCaptureCount.coerceAtLeast(1)
        val uris: List<Uri> = when (action) {
            ACTION_SEND -> extractSingleUri(intent)?.let(::listOf).orEmpty()
            ACTION_SEND_MULTIPLE -> extractMultipleUris(intent, cap)
            else -> emptyList()
        }

        val uriStrings = uris.take(cap).map(Uri::toString)
        val fileSizes = if (contentResolver != null) {
            queryContentSizes(contentResolver, uris.take(cap))
        } else {
            emptyMap()
        }

        return parseRaw(
            action = action,
            mimeType = intent.type,
            uris = uriStrings,
            sourceLabel = sourceLabel,
            fileSizesBytes = fileSizes,
        )
    }

    /**
     * Pure Kotlin entrypoint for parsing raw intent fields without Android framework types.
     */
    fun parseRaw(
        action: String?,
        mimeType: String?,
        uris: List<String>,
        sourceLabel: String? = null,
        fileSizesBytes: Map<String, Long> = emptyMap(),
    ): ShareSignRequest? {
        val isMultiple = when (action) {
            ACTION_SEND -> false
            ACTION_SEND_MULTIPLE -> true
            else -> return null
        }
        val cleanedUris = uris.map(String::trim).filter(String::isNotEmpty)
        if (cleanedUris.isEmpty()) return null

        val normalizedUris = if (isMultiple) cleanedUris else listOf(cleanedUris.first())
        val normalizedMime = mimeType?.trim()?.takeIf { it.isNotEmpty() }
        val sanitizedSource = sanitizeSourceLabel(sourceLabel)

        return ShareSignRequest(
            uris = normalizedUris,
            mimeType = normalizedMime,
            sourceLabel = sanitizedSource,
            isMultiple = isMultiple,
            fileSizesBytes = fileSizesBytes,
            requiresUserConfirmation = true,
        )
    }

    private fun extractSingleUri(intent: Intent): Uri? {
        val extraUri = runCatching {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }.getOrNull()
        if (extraUri != null) return extraUri

        val clip = intent.clipData ?: return null
        return if (clip.itemCount > 0) clip.getItemAt(0)?.uri else null
    }

    private fun extractMultipleUris(intent: Intent, maxCaptureCount: Int): List<Uri> {
        val extraUris = runCatching {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }.getOrNull()?.filterNotNull().orEmpty()
        if (extraUris.isNotEmpty()) {
            return extraUris.take(maxCaptureCount)
        }

        val clip = intent.clipData ?: return emptyList()
        val count = minOf(clip.itemCount, maxCaptureCount)
        val result = ArrayList<Uri>(count)
        for (i in 0 until count) {
            clip.getItemAt(i)?.uri?.let(result::add)
        }
        return result
    }

    private fun queryContentSizes(
        contentResolver: ContentResolver,
        uris: List<Uri>,
    ): Map<String, Long> {
        val sizes = LinkedHashMap<String, Long>()
        for (uri in uris) {
            val uriString = uri.toString()
            if (!ShareSignPolicy.isValidContentUri(uriString)) continue
            val size = querySingleContentSize(contentResolver, uri) ?: continue
            sizes[uriString] = size
        }
        return sizes
    }

    private fun querySingleContentSize(contentResolver: ContentResolver, uri: Uri): Long? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else null
                } else {
                    null
                }
            }
        }.getOrNull()

    private fun sanitizeSourceLabel(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = buildString(minOf(raw.length, MAX_SOURCE_LABEL_CHARS)) {
            for (ch in raw.trim()) {
                if (!Character.isISOControl(ch)) {
                    append(ch)
                    if (length >= MAX_SOURCE_LABEL_CHARS) break
                }
            }
        }.trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }
}
