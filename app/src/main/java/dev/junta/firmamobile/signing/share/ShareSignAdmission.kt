package dev.junta.firmamobile.signing.share

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import androidx.annotation.WorkerThread
import dev.junta.firmamobile.shareintake.ShareKind
import dev.junta.firmamobile.shareintake.ShareLimits
import dev.junta.firmamobile.shareintake.ShareMetadata
import dev.junta.firmamobile.shareintake.SharePlan
import dev.junta.firmamobile.shareintake.ShareResolver
import dev.junta.firmamobile.shareintake.SharedDocument
import dev.junta.firmamobile.shareintake.planAndroidShare
import dev.junta.firmamobile.ui.localSigningMetadata
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ShareSignRequest(val uri: String, private val mime: String) {
    /** Canonical projection: no third-party extras, nested intents or launch instructions. */
    @WorkerThread
    fun review(resolver: ShareResolver): SharedDocument? {
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val plan = planAndroidShare(intent, resolver, ShareLimits(items = 1))
        return (plan as? SharePlan.Review)?.documents?.singleOrNull()?.takeIf { it.kind == ShareKind.PDF }
    }

    override fun toString(): String = "ShareSignRequest(redacted)"
}

private const val SHARE_SECONDS = 120L

/** Process-local one-use handoff. An exported launcher intent alone cannot create a request. */
internal class ShareSignAdmission(
    private val ttlNanos: Long = TimeUnit.SECONDS.toNanos(SHARE_SECONDS),
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private class Slot(val request: ShareSignRequest, val receivedAt: Long)
    private var slot: Slot? = null
    private var sequence = 0L
    private val ticket = MutableStateFlow<Long?>(null)
    val pending = ticket.asStateFlow()

    @Synchronized
    fun launchPending(request: ShareSignRequest, open: () -> Boolean): Boolean {
        if (slot?.let(::fresh) == true) return false
        clear()
        val delivery = Slot(request, nowNanos())
        val opened = runCatching(open).getOrDefault(false)
        if (opened) {
            slot = delivery
            ticket.value = ++sequence
        }
        return opened
    }

    @Synchronized
    fun available(expected: Long): Boolean {
        if (ticket.value != expected) return false
        val live = slot?.let(::fresh) == true
        if (!live) clear()
        return live
    }

    @Synchronized
    fun reject(expected: Long) {
        if (ticket.value == expected) clear()
    }

    @Synchronized
    fun take(expected: Long): ShareSignRequest? {
        if (ticket.value != expected) return null
        val result = slot?.takeIf(::fresh)?.request
        clear()
        return result
    }

    @Synchronized
    fun clear() {
        slot = null
        ticket.value = null
    }

    private fun fresh(value: Slot) = nowNanos() - value.receivedAt in 0 until ttlNanos
}

internal object ShareSignAdmissionRegistry {
    val current = ShareSignAdmission()
}

internal fun allowedSource(uri: Uri, packageName: String): Boolean =
    uri.scheme == "content" && !uri.authority.isNullOrBlank() && uri.userInfo == null &&
        uri.encodedAuthority == uri.authority && !uri.authority.orEmpty().startsWith(packageName, ignoreCase = true)

internal class GrantedShareResolver(private val context: Context) : ShareResolver {
    override fun hasReadGrant(uri: String): Boolean {
        val value = Uri.parse(uri)
        return allowedSource(value, context.packageName) && context.checkUriPermission(
            value, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun describe(uri: String): ShareMetadata {
        require(hasReadGrant(uri))
        val document = Uri.parse(uri)
        val metadata = localSigningMetadata(context, document, "documento.pdf")
        return ShareMetadata(metadata.name, context.contentResolver.getType(document), metadata.size)
    }

    override fun open(uri: String) = if (hasReadGrant(uri)) {
        context.contentResolver.openInputStream(Uri.parse(uri))
    } else {
        null
    }
}
