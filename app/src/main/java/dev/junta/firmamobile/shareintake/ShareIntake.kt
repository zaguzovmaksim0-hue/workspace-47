package dev.junta.firmamobile.shareintake

import java.io.IOException
import java.io.InputStream
import java.util.Collections

/**
 * A projection of ACTION_VIEW (data) or ACTION_SEND[_MULTIPLE] (EXTRA_STREAM, ClipData or both).
 * The caller must preserve order, reject non-URI items and never flatten nested intents. [hasReadFlag]
 * is the outer Intent's FLAG_GRANT_READ_URI_PERMISSION, not evidence of access by itself.
 */
internal class ShareRequest(
    val action: String?,
    val mime: String?,
    val hasReadFlag: Boolean,
    val dataUri: String? = null,
    val streams: List<String>? = null,
    val clips: List<String>? = null,
)

internal class ShareMetadata(val displayName: String?, val mime: String?, val size: Long? = null)

/** Local content only. Check the exact transient read grant; do not infer it from provider visibility. */
internal interface ShareResolver {
    fun hasReadGrant(uri: String): Boolean
    fun describe(uri: String): ShareMetadata
    fun open(uri: String): InputStream?
}

private const val MAX_ITEMS = 16
private const val MAX_ITEM_BYTES = 10 * 1024 * 1024
private const val MAX_BATCH_BYTES = 32 * 1024 * 1024

internal class ShareLimits(
    val items: Int = MAX_ITEMS,
    val itemBytes: Int = MAX_ITEM_BYTES,
    val totalBytes: Int = MAX_BATCH_BYTES,
) {
    init {
        require(items in 1..MAX_ITEMS && itemBytes in 1..MAX_ITEM_BYTES && totalBytes in 1..MAX_BATCH_BYTES)
    }
}

internal enum class ShareIssue {
    UNEXPECTED_ACTION, INVALID_COUNT, CONFLICTING_URIS, INVALID_URI, READ_DENIED, UNREADABLE,
    ITEM_LIMIT, BATCH_LIMIT, SIZE_CHANGED, EMPTY, UNKNOWN_FORMAT, MIME_MISMATCH, UNSAFE_NAME,
}

internal sealed interface SharePlan {
    class Review internal constructor(documents: List<SharedDocument>) : SharePlan {
        val documents: List<SharedDocument> = Collections.unmodifiableList(documents.toList())
        val totalBytes = this.documents.sumOf { it.size }
    }

    data class Rejected(val reason: ShareIssue) : SharePlan
}

internal class IntakeException(val issue: ShareIssue) : IOException()

internal fun checkIntake(condition: Boolean, issue: ShareIssue) {
    if (!condition) throw IntakeException(issue)
}

/**
 * Run on a worker thread. Scan one bounded stream at a time, without persisting URI permissions,
 * copying to disk or launching a viewer. A single bad item rejects the entire batch.
 */
internal fun planShare(
    request: ShareRequest,
    resolver: ShareResolver,
    limits: ShareLimits = ShareLimits(),
): SharePlan = try {
    val uris = request.validatedUris(limits.items)
    checkIntake(uris.all(resolver::hasReadGrant), ShareIssue.READ_DENIED)
    val documents = mutableListOf<SharedDocument>()
    var remaining = limits.totalBytes
    for (uri in uris) {
        checkIntake(resolver.hasReadGrant(uri), ShareIssue.READ_DENIED)
        val metadata = resolver.describe(uri)
        val budget = ReadBudget(limits.itemBytes, remaining, metadata.size)
        val formats = matchingFormats(request.mime, metadata.mime)
        val scan = scanDocument(uri, resolver, budget)
        checkIntake(scan.kind in formats, ShareIssue.MIME_MISMATCH)
        val name = reviewedName(metadata.displayName, scan.kind, documents.map { it.name })
        documents += SharedDocument(uri, name, scan)
        remaining -= scan.size
    }
    SharePlan.Review(documents)
} catch (failure: IntakeException) {
    SharePlan.Rejected(failure.issue)
} catch (_: SecurityException) {
    SharePlan.Rejected(ShareIssue.READ_DENIED)
} catch (_: IOException) {
    SharePlan.Rejected(ShareIssue.UNREADABLE)
} catch (_: IllegalArgumentException) {
    SharePlan.Rejected(ShareIssue.UNREADABLE)
}
