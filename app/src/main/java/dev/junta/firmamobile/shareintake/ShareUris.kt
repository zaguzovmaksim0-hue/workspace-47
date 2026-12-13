package dev.junta.firmamobile.shareintake

import java.net.URI
import java.text.Normalizer
import java.util.Locale

private const val ACTION_VIEW = "android.intent.action.VIEW"
private const val ACTION_SEND = "android.intent.action.SEND"
private const val SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
private const val MAX_URI = 8192
private val authority = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,254}")
private val invalidPath = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\uFFFD\\]|%[0-9a-fA-F]{2}""")

internal fun ShareRequest.validatedUris(maxItems: Int): List<String> {
    checkIntake(hasReadFlag, ShareIssue.READ_DENIED)
    val primary = when (action) {
        ACTION_VIEW -> {
            checkIntake(streams == null, ShareIssue.CONFLICTING_URIS)
            listOfNotNull(dataUri)
        }
        ACTION_SEND, SEND_MULTIPLE -> {
            checkIntake(dataUri == null, ShareIssue.CONFLICTING_URIS)
            streams ?: clips.orEmpty()
        }
        else -> throw IntakeException(ShareIssue.UNEXPECTED_ACTION)
    }
    val countLimit = if (action == SEND_MULTIPLE) maxItems else 1
    checkIntake(primary.size in 1..countLimit, ShareIssue.INVALID_COUNT)
    val snapshot = primary.toList()
    checkIntake(clips == null || snapshot == clips, ShareIssue.CONFLICTING_URIS)
    checkIntake(snapshot.map(::documentKey).distinct().size == snapshot.size, ShareIssue.CONFLICTING_URIS)
    return snapshot
}

// Never convert a provider ID to a file path or rebuild the URI. Decoding here is for validation
// and duplicate detection only: a SAF document ID can legitimately contain %3A and %2F.
private fun documentKey(raw: String): String {
    checkIntake(raw.length in 1..MAX_URI, ShareIssue.INVALID_URI)
    val uri = try {
        URI.create(raw)
    } catch (_: IllegalArgumentException) {
        throw IntakeException(ShareIssue.INVALID_URI)
    }
    val provider = uri.rawAuthority.orEmpty()
    checkIntake(uri.scheme == "content" && authority.matches(provider), ShareIssue.INVALID_URI)
    checkIntake(uri.rawQuery == null && uri.rawFragment == null, ShareIssue.INVALID_URI)
    val path = Normalizer.normalize(uri.path.orEmpty(), Normalizer.Form.NFKC)
    checkIntake(path.startsWith('/') && !invalidPath.containsMatchIn(path), ShareIssue.INVALID_URI)
    val parts = path.drop(1).split('/')
    checkIntake(parts.none { it.isBlank() || it.trim() in setOf(".", "..") }, ShareIssue.INVALID_URI)
    return provider.lowercase(Locale.ROOT) + path
}
