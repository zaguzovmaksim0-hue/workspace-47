package dev.junta.firmamobile.signing.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import androidx.core.content.IntentCompat

/**
 * Pure zero-IPC parser that extracts a bounded [ShareSignRequest] from an untrusted Android
 * ACTION_SEND or ACTION_SEND_MULTIPLE Intent without calling ContentResolver or trusting extras.
 */
object ShareSignIntentParser {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private const val MAX_SOURCE_LABEL_CHARS = 128

    /**
     * Parses an Android [Intent] into a normalized [ShareSignRequest] with zero IPC, or returns
     * null when the action is unsupported or no URIs are present. Validation of URI schemes,
     * authorities, path traversal, MIME types, and batch caps is enforced downstream by
     * [ShareSignAdmission] and [ShareSignBoundedReader] before any ContentResolver access.
     */
    fun parse(
        intent: Intent?,
        unverifiedSourceLabel: String? = null,
        maxCaptureCount: Int = ShareSignAdmission.DEFAULT_MAX_FILE_COUNT + 1,
    ): ShareSignRequest? {
        val action = intent?.action?.takeIf { it == ACTION_SEND || it == ACTION_SEND_MULTIPLE }
            ?: return null
        val cap = maxCaptureCount.coerceAtLeast(1)
        val uris: List<Uri> = when (action) {
            ACTION_SEND -> extractSingleUri(intent)?.let(::listOf).orEmpty()
            ACTION_SEND_MULTIPLE -> extractMultipleUris(intent, cap)
            else -> emptyList()
        }
        return parseRaw(
            action = action,
            mimeType = intent.type,
            uris = uris.take(cap).map(Uri::toString),
            unverifiedSourceLabel = unverifiedSourceLabel,
        )
    }

    /**
     * Pure Kotlin entrypoint for parsing raw intent fields without Android framework types or IPC.
     */
    fun parseRaw(
        action: String?,
        mimeType: String?,
        uris: List<String>,
        unverifiedSourceLabel: String? = null,
    ): ShareSignRequest? {
        val isMultiple = when (action) {
            ACTION_SEND -> false
            ACTION_SEND_MULTIPLE -> true
            else -> null
        }
        val cleanedUris = uris.map(String::trim).filter(String::isNotEmpty)
        return if (isMultiple == null || cleanedUris.isEmpty()) {
            null
        } else {
            ShareSignRequest(
                uris = if (isMultiple) cleanedUris else listOf(cleanedUris.first()),
                mimeType = ShareSignPolicy.normalizeMimeType(mimeType),
                unverifiedSourceLabel = sanitizeSourceLabel(unverifiedSourceLabel),
                isMultiple = isMultiple,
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

    private fun extractMultipleUris(intent: Intent, maxCaptureCount: Int): List<Uri> {
        val extraUris = filterSafeParcelables(readRawStreamList(intent), Uri::class.java, maxCaptureCount)
        return if (extraUris.isNotEmpty()) {
            extraUris
        } else {
            val clip = intent.clipData
            if (clip == null) {
                emptyList()
            } else {
                (0 until minOf(clip.itemCount, maxCaptureCount)).mapNotNull { clip.getItemAt(it)?.uri }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readRawStreamList(intent: Intent): List<*>? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM)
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
