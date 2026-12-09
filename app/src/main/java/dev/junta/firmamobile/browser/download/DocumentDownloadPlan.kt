package dev.junta.firmamobile.browser.download

import android.os.Build
import android.os.Looper
import androidx.annotation.WorkerThread
import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val DOWNLOAD_HTTPS_PORT = 443

/** Reads the browser's current cookies for one request address. */
internal fun interface CookieLookup { fun cookieFor(url: String): String? }

/** Never a data class: URLs, cookies and form fields must not appear in
 * generated toString output, Intent extras, saved state or diagnostics. */
internal class DocumentDownloadPlan private constructor(
    /** Null for a document that the page already holds (blob: or data:). */
    val url: URI?,
    val sourceOrigin: String,
    val targetOrigin: String,
    val fileName: String,
    val mimeType: String,
    val lengthHint: Long,
    val userAgent: String,
    internal val referrer: URI,
    internal val cookies: CookieLookup?,
    internal val form: FormSubmission?,
    internal val inline: StagedDocument?,
    internal val clientIdentity: ClientTlsIdentity?,
) {
    /** Same registrable domain (sede.example.es and www.example.es), as browsers scope cookies. */
    val sameSite: Boolean get() = url?.let { site(referrer.host) == site(it.host) } ?: true
    val sendsSession: Boolean get() = cookies != null && sameSite
    val replaysForm: Boolean get() = form != null
    val isInline: Boolean get() = inline != null

    private val discarded = AtomicBoolean(false)

    /** A staging record can exist before a document is valid for presentation. */
    internal fun canPresent(): Boolean = when {
        inline != null -> !discarded.get() && inline.bytes in 1..MAX_BYTES
        form != null || clientIdentity != null -> !discarded.get()
        else -> true // A fresh ticket may explicitly offer the same stateless GET.
    }

    /** Check a claimed file on a worker before exposing Save. */
    @WorkerThread internal fun completeOnDisk(): Boolean =
        canPresent() && (inline == null || matchesLength(inline))

    /** Releases the form body and any document already staged for this offer. */
    fun discard() { beginDiscard()?.invoke() }

    /** Retire resource ownership immediately; the caller must complete disposal outside its monitor. */
    internal fun beginDiscard(): (() -> Unit)? {
        if (!discarded.compareAndSet(false, true)) return null
        return {
            clientIdentity?.close()
            form?.close()
            inline?.let(DownloadStageIo::close)
        }
    }

    companion object {
        const val MAX_BYTES = 32L * 1024 * 1024

        /** Takes ownership of [form]; it is discarded when no plan is returned. */
        fun create(page: String, url: String, proposedName: String?, mimeType: String?, lengthHint: Long,
            userAgent: String?, cookies: CookieLookup? = null, form: FormSubmission? = null,
            clientIdentity: ClientTlsIdentity? = null): DocumentDownloadPlan? {
            val source = PublicBrowserAddress.parseNavigation(page.substringBefore('#'))
            // A fragment has no HTTP meaning; it is dropped, never sent.
            val target = PublicBrowserAddress.parseNavigation(url.substringBefore('#'))
            val ua = agent(userAgent)
            if (source == null || target == null || ua == null || lengthHint < -1 || lengthHint > MAX_BYTES) {
                form?.close(); clientIdentity?.close(); return null
            }
            val sessionCookies = cookies?.takeIf {
                standardPort(source) && standardPort(target) && site(source.host) == site(target.host)
            }
            val acceptedIdentity = clientIdentity?.takeIf {
                permitsIdentity(it, source, target, if (form == null) "GET" else "POST")
            }
            if (acceptedIdentity == null) clientIdentity?.close()
            return DocumentDownloadPlan(target, origin(source), origin(target), DownloadFileName.safe(proposedName),
                mime(mimeType), lengthHint, ua, source, sessionCookies, form, null, acceptedIdentity)
        }

        private fun permitsIdentity(identity: ClientTlsIdentity, source: URI, target: URI, method: String): Boolean {
            val port = if (target.port == -1) DOWNLOAD_HTTPS_PORT else target.port
            val transfer = identity.transfer
            val exactOrigin = origin(source) == origin(target)
            val matchingEndpoint = identity.appliesTo(target.host, port)
            val sourceAllowed = when {
                transfer != null -> exactOrigin && transfer.matches(target, method)
                !standardPort(target) -> exactOrigin
                else -> standardPort(source)
            }
            return matchingEndpoint && sourceAllowed
        }

        /** Takes ownership of [staged]; it is deleted when no plan is returned. */
        fun inline(
            page: String, staged: StagedDocument, proposedName: String?, mimeType: String?, userAgent: String?,
        ): DocumentDownloadPlan? {
            val source = PublicBrowserAddress.parseNavigation(page.substringBefore('#'))
            val ua = agent(userAgent)
            // The WebView callback only has the writer's receipt. Do not stat here on the UI
            // thread; the model must revalidate it on IO after the one-shot claim.
            val complete = staged.bytes in 0..MAX_BYTES &&
                (DownloadStageIo.onMain() || matchesLength(staged))
            if (source == null || ua == null || !complete) { DownloadStageIo.close(staged); return null }
            return DocumentDownloadPlan(null, origin(source), origin(source), DownloadFileName.safe(proposedName),
                mime(mimeType), staged.bytes, ua, source, null, null, staged, null)
        }

        private fun matchesLength(staged: StagedDocument): Boolean = try {
            staged.file.length() == staged.bytes
        } catch (_: SecurityException) {
            false
        }

        fun site(host: String): String {
            val lower = host.lowercase(java.util.Locale.ROOT)
            return runCatching { "https://$lower/".toHttpUrl().topPrivateDomain() }.getOrNull() ?: lower
        }
        private fun agent(value: String?) = value.orEmpty().takeIf { ua ->
            ua.length <= 2048 && ua.all { it.code in 0x20..0x7e }
        }
        private fun mime(value: String?) = value?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)
            ?.takeIf { it.length <= 127 && MIME.matches(it) } ?: "application/octet-stream"
        private val MIME = Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")
        private fun standardPort(uri: URI) = uri.port == -1 || uri.port == DOWNLOAD_HTTPS_PORT
        private fun origin(uri: URI): String {
            val host = uri.host.lowercase(java.util.Locale.ROOT)
            return if (standardPort(uri)) "https://$host" else "https://$host:${uri.port}"
        }
    }
}

/** File work never runs on Android's UI thread. JVM-only consumers have no Android looper. */
internal object DownloadStageIo {
    fun onMain(): Boolean = Build.VERSION.SDK_INT > 0 && Looper.getMainLooper().isCurrentThread

    fun close(document: StagedDocument) {
        if (onMain()) Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { document.close() })
        else document.close()
    }
}

/** A slot owns a single offer. Claim/expiry/revoke detach its owner under the monitor;
 * validation and disposal happen outside it, and a stale timer can never affect a new owner. */
internal class DownloadTicketStore(
    private val schedule: ((() -> Unit) -> Future<*>)?,
    private val nowNanos: () -> Long,
) {
    constructor(nowNanos: () -> Long = System::nanoTime) : this(null, nowNanos)

    private class Slot(val token: String, val plan: DocumentDownloadPlan, val born: Long, val timer: Future<*>?)
    private var slot: Slot? = null

    /** Caller retains ownership if the offer is refused. */
    fun offer(plan: DocumentDownloadPlan): String? = withLiveSlot { now ->
        if (slot != null || !plan.canPresent()) null else scheduleSlot(plan, now)
    }

    private fun scheduleSlot(plan: DocumentDownloadPlan, now: Long): String? {
        val token = UUID.randomUUID().toString()
        return try {
            val timer = schedule?.invoke { revoke(token) }
            slot = Slot(token, plan, now, timer)
            token
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    /** Claim is purely in memory, including on Activity creation. */
    fun claim(token: String): DocumentDownloadPlan? = withLiveSlot {
        slot?.takeIf { it.token == token }?.let { detach(it) }
    }

    /** On the UI thread take only transfers ownership; the model verifies staged bytes on IO.
     * A worker consuming a file directly gets the existing synchronous validation contract. */
    fun take(token: String): DocumentDownloadPlan? = claim(token)?.let { plan ->
        if (DownloadStageIo.onMain() || plan.completeOnDisk()) plan else { plan.discard(); null }
    }

    fun revoke(token: String) {
        val release = synchronized(this) { slot?.takeIf { it.token == token }?.let { detach(it).beginDiscard() } }
        release?.invoke()
    }

    private inline fun <T> withLiveSlot(action: (Long) -> T): T {
        var release: (() -> Unit)? = null
        try {
            return synchronized(this) {
                val now = nowNanos()
                val expired = slot?.takeUnless { now - it.born in 0 until TTL_NANOS }
                release = expired?.let { detach(it).beginDiscard() }
                action(now)
            }
        } finally { release?.invoke() }
    }

    private fun detach(owner: Slot): DocumentDownloadPlan {
        slot = null
        owner.timer?.cancel(false)
        return owner.plan
    }

    companion object {
        const val TTL_MILLIS = 120_000L
        private const val TTL_NANOS = 120_000_000_000L
    }
}

internal object DocumentDownloadTickets {
    private val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    val store = DownloadTicketStore({ task ->
        timer.schedule(Runnable(task), DownloadTicketStore.TTL_MILLIS, TimeUnit.MILLISECONDS)
    }, System::nanoTime)
}
