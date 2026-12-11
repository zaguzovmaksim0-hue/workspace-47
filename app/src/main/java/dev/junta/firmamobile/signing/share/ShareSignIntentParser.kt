package dev.junta.firmamobile.signing.share

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Pure zero-IPC parser that extracts a bounded single-document [ShareSignRequest] from an untrusted
 * Android [Intent.ACTION_SEND] Intent without calling ContentResolver or trusting extras.
 * [Intent.ACTION_SEND_MULTIPLE] is explicitly rejected even if it carries only a single URI.
 */
object ShareSignIntentParser {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private const val MAX_SOURCE_LABEL_CHARS = 128

    /**
     * Parses an Android [Intent] into a normalized single-URI [ShareSignRequest] with zero IPC, or
     * returns null when the action is not [ACTION_SEND] (including [ACTION_SEND_MULTIPLE]) or no
     * URI is present. Validation of URI schemes, authorities, path traversal, MIME types, and size
     * caps is enforced downstream by [ShareSignAdmission] and [ShareSignBoundedReader] before any
     * ContentResolver access.
     */
    fun parse(
        intent: Intent?,
        unverifiedSourceLabel: String? = null,
        maxCaptureCount: Int = ShareSignAdmission.DEFAULT_MAX_FILE_COUNT,
    ): ShareSignRequest? {
        val action = intent?.action?.takeIf { it == ACTION_SEND } ?: return null
        val cap = maxCaptureCount.coerceAtLeast(1)
        val uris = extractSingleUri(intent)?.let(::listOf).orEmpty()
        return parseRaw(
            action = action,
            mimeType = intent.type,
            uris = uris.take(cap).map(Uri::toString),
            unverifiedSourceLabel = unverifiedSourceLabel,
        )
    }

    /**
     * Pure Kotlin entrypoint for parsing raw intent fields without Android framework types or IPC.
     * Explicitly rejects [ACTION_SEND_MULTIPLE] and any action other than [ACTION_SEND].
     */
    fun parseRaw(
        action: String?,
        mimeType: String?,
        uris: List<String>,
        unverifiedSourceLabel: String? = null,
    ): ShareSignRequest? {
        val cleanedUris = uris.map(String::trim).filter(String::isNotEmpty)
        return if (action != ACTION_SEND || cleanedUris.isEmpty()) {
            null
        } else {
            ShareSignRequest(
                uris = listOf(cleanedUris.first()),
                mimeType = ShareSignPolicy.normalizeMimeType(mimeType),
                unverifiedSourceLabel = sanitizeSourceLabel(unverifiedSourceLabel),
                isMultiple = false,
                fileSizesBytes = emptyMap(),
                requiresUserConfirmation = true,
            )
        }
    }

    internal fun <T : Any> filterSafeParcelables(
        rawItems: List<*>?,
        expectedType: Class<T>,
        maxCount: Int,
    ): List<T> {
        if (rawItems == null || maxCount <= 0) return emptyList()
        val result = ArrayList<T>(minOf(rawItems.size, maxCount))
        for (item in rawItems) {
            if (expectedType.isInstance(item)) {
                expectedType.cast(item)?.let(result::add)
                if (result.size >= maxCount) break
            }
        }
        return result
    }

    private fun extractSingleUri(intent: Intent): Uri? {
        val extraUri = runCatching {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }.getOrNull()
        val clipUri = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        return extraUri ?: clipUri
    }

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
