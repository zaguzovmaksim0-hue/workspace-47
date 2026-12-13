package dev.junta.firmamobile.shareintake

import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import androidx.annotation.WorkerThread
import androidx.core.content.IntentCompat

/**
 * Translate only the document carriers. Never coerce a text share to a URI, follow a nested Intent,
 * persist a grant, or invoke an Android component. The host supplies a grant-aware local resolver.
 */
@WorkerThread
internal fun planAndroidShare(
    intent: Intent,
    resolver: ShareResolver,
    limits: ShareLimits = ShareLimits(),
): SharePlan = try {
    val projected = projectIncomingShare(intent, limits.items)
    planShare(projected, resolver, limits)
} catch (failure: IntakeException) {
    SharePlan.Rejected(failure.issue)
} catch (_: BadParcelableException) {
    SharePlan.Rejected(ShareIssue.CONFLICTING_URIS)
} catch (_: ClassCastException) {
    SharePlan.Rejected(ShareIssue.CONFLICTING_URIS)
}

private fun Intent.streams(limit: Int): List<String>? {
    if (!hasExtra(Intent.EXTRA_STREAM)) return null
    val uris: List<*>? = when (action) {
        Intent.ACTION_SEND ->
            IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)?.let { listOf(it) }
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
    if (uris == null) throw IntakeException(ShareIssue.CONFLICTING_URIS)
    checkIntake(uris.size in 1..limit, ShareIssue.INVALID_COUNT)
    return uris.map { (it as? Uri)?.toString() ?: throw IntakeException(ShareIssue.CONFLICTING_URIS) }
}

private fun Intent.clipUris(limit: Int): List<String>? = clipData?.let { clip ->
    checkIntake(clip.itemCount in 1..limit, ShareIssue.INVALID_COUNT)
    List(clip.itemCount) { index ->
        val item = clip.getItemAt(index)
        checkIntake(item.intent == null, ShareIssue.CONFLICTING_URIS)
        item.uri?.toString() ?: throw IntakeException(ShareIssue.CONFLICTING_URIS)
    }
}

/** Carrier validation only. The receiver must still call planAndroidShare before review. */
internal fun projectIncomingShare(intent: Intent, itemLimit: Int): ShareRequest {
    val hasGrant = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
    checkIntake(hasGrant, ShareIssue.READ_DENIED)
    checkIntake(intent.selector == null, ShareIssue.CONFLICTING_URIS)
    return ShareRequest(
        action = intent.action,
        mime = intent.type,
        hasReadFlag = hasGrant,
        dataUri = intent.dataString,
        streams = intent.streams(itemLimit),
        clips = intent.clipUris(itemLimit),
    )
}
