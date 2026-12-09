package dev.junta.firmamobile.browser.download

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

/** UI-thread offer handling; request evidence itself is synchronized because
 * WebView resource observation runs on an IO thread. Every rejected download
 * is explained to the user; nothing is dropped silently. */
internal class BrowserDownloadCapture(private val view: WebView) {
    private val evidence = DownloadRequestEvidence()
    private val main = Handler(Looper.getMainLooper())
    private var launcher: ((WebView, Intent) -> Boolean)? = null
    private var canRespond: () -> Boolean = { false }
    private var clientIdentity: (java.net.URI, String) -> ClientTlsIdentity? = { _, _ -> null }
    private var pageScript: ScriptHandler? = null
    private var pending: PageRead? = null
    private var closed = false
    private class PopupBinding(val provenance: PopupDownloadProvenance<WebView>, val currentEpoch: () -> Long?)
    @Volatile private var popupBinding: PopupBinding? = null

    fun bindPopup(provenance: PopupDownloadProvenance<WebView>, currentEpoch: () -> Long?) {
        invalidatePopup()
        popupBinding = PopupBinding(provenance, currentEpoch)
    }

    fun invalidatePopup() {
        popupBinding?.provenance?.invalidate()
        popupBinding = null
    }

    fun observePopup(request: WebResourceRequest) = observePopupRequest(request, intercepted = false)

    fun popupPageStarted(url: String) {
        popupBinding?.provenance?.pageStarted(view, url)
    }

    private fun observePopupRequest(request: WebResourceRequest, intercepted: Boolean) {
        try {
            if (request.isForMainFrame) {
                val record = popupBinding?.provenance
                if (intercepted) record?.intercept(view, request.url.toString(), request.method, request.isRedirect)
                else record?.observe(view, request.url.toString(), request.method, request.isRedirect)
            }
        } catch (_: Exception) {
            invalidatePopup()
        }
    }

    private fun consumePopup(target: String): String? {
        val binding = popupBinding ?: return null
        val epoch = runCatching(binding.currentEpoch).getOrNull()
        val source = binding.provenance.consume(view, epoch, target)
        popupBinding = null
        return source
    }

    fun configure(allowed: () -> Boolean, launch: ((WebView, Intent) -> Boolean)?) {
        canRespond = allowed; launcher = launch
        view.setDownloadListener { url, userAgent, disposition, mimeType, length ->
            offer(url, userAgent, disposition, mimeType, length)
        }
        if (pageScript == null && launch != null) pageScript = runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(view, DownloadPageScript.SOURCE, setOf("*"))
            } else null
        }.getOrNull()
    }
    /** Supplies a certificate only for an explicitly authorized download endpoint. */
    fun setClientIdentity(provider: (java.net.URI, String) -> ClientTlsIdentity?) { clientIdentity = provider }
    fun observe(request: WebResourceRequest) {
        try {
            evidence.record(request.url.toString(), request.method)
            observePopupRequest(request, intercepted = true)
        } catch (_: Exception) {
            evidence.clear()
            invalidatePopup()
        }
    }
    fun clear() { invalidatePopup(); evidence.clear(); pending?.cancel(); pending = null }
    fun close(rendererGone: Boolean = false) {
        closed = true; clear(); launcher = null; canRespond = { false }; clientIdentity = { _, _ -> null }
        if (!rendererGone) {
            runCatching { pageScript?.remove() }
            view.setDownloadListener(null)
        }
        pageScript = null
    }

    internal fun offer(url: String?, userAgent: String?, disposition: String?, mimeType: String?, length: Long): Boolean =
        withPopupDownloadAttempt(::invalidatePopup) { offerDownload(url, userAgent, disposition, mimeType, length) }

    private fun offerDownload(url: String?, userAgent: String?, disposition: String?, mimeType: String?, length: Long): Boolean {
        if (launcher == null || closed || !view.isAttachedToWindow) return false
        return when {
            isDownloadBusy() -> reject(DownloadFailureReason.DOWNLOAD_BUSY)
            url == null -> reject(DownloadFailureReason.INVALID_ADDRESS)
            else -> offerFromPage(url, userAgent, disposition, mimeType, length)
        }
    }

    // A dialog over the page (site information, a system prompt) takes window focus.
    private fun isDownloadBusy(): Boolean =
        !hasDownloadFocus() || pending != null || !runCatching(canRespond).getOrDefault(false)

    private fun hasDownloadFocus(): Boolean = view.isShown && view.hasWindowFocus()

    private fun offerFromPage(
        raw: String, userAgent: String?, disposition: String?, mimeType: String?, length: Long,
    ): Boolean {
        val pageUrl = view.url
        if (pageUrl != null && pageUrl.substringBefore('#') != "about:blank") invalidatePopup()
        val source = resolveBrowserDownloadSource(pageUrl, evidence.methodOf(raw)) { consumePopup(raw) }
            ?: return reject(unavailableDownloadSource(raw))
        // Popup provenance proves only GET and the exact origin, not a TLS grant.
        // identityFor still consults this child view's own independently authorized provider.
        val page = source.page
        fun guessedName() = suggestedName(raw, disposition, mimeType)
        return when (selectBrowserDownloadRoute(raw, source.method)) {
            BrowserDownloadRoute.DATA -> start(DataRead(page, raw, disposition, mimeType, userAgent))
            BrowserDownloadRoute.BLOB -> start(BlobRead(page, raw, disposition, mimeType, userAgent))
            BrowserDownloadRoute.POST -> start(FormRead(page, raw, guessedName(), mimeType, length, userAgent))
            BrowserDownloadRoute.UNSUPPORTED -> reject(rejectedNetworkDownload(raw, source.method, length))
            BrowserDownloadRoute.GET -> DocumentDownloadPlan.create(page, raw, guessedName(), mimeType, length,
                userAgent, cookiesFor(source, raw), null, identityFor(raw, "GET"))?.let(::deliver)
                ?: reject(rejectedNetworkDownload(raw, source.method, length))
        }
    }

    private fun cookiesFor(source: BrowserDownloadSource, target: String): CookieLookup? {
        val lookup = browserCookies()
        return when {
            !source.fromPopup -> lookup
            !source.allowsBrowserCookiesAt(target) -> null
            else -> CookieLookup { url ->
                if (source.allowsBrowserCookiesAt(url)) lookup.cookieFor(url) else null
            }
        }
    }

    private fun identityFor(url: String, method: String) = PublicBrowserAddress.parseNavigation(url.substringBefore('#'))?.let {
        runCatching { clientIdentity(it, method) }.getOrNull()
    }

    private fun start(read: PageRead): Boolean {
        pending = read
        notice(R.string.document_download_preparing, Toast.LENGTH_SHORT)
        // A renderer that disappears may never answer evaluateJavascript.
        main.postAtTime({
            if (pending === read) { read.cancel(); finish(read, null, read.unavailable) }
        }, read, android.os.SystemClock.uptimeMillis() + 75_000L)
        read.begin()
        return true
    }

    private fun finish(read: PageRead, plan: DocumentDownloadPlan?, failure: DownloadFailureReason) {
        main.removeCallbacksAndMessages(read)
        if (pending !== read) { plan?.discard(); return }
        pending = null
        when {
            closed -> plan?.discard()
            plan != null -> {
                if (!view.isAttachedToWindow || !view.isShown || !runCatching(canRespond).getOrDefault(false)) {
                    plan.discard(); reject(DownloadFailureReason.DOWNLOAD_BUSY)
                } else deliver(plan)
            }
            else -> reject(failure)
        }
    }

    private fun deliver(plan: DocumentDownloadPlan): Boolean {
        val launch = launcher
        return when {
            launch == null || closed -> { plan.discard(); false }
            !plan.canPresent() -> { plan.discard(); reject(DownloadFailureReason.DOCUMENT_UNAVAILABLE) }
            else -> launchDownload(plan, launch)
        }
    }

    private fun launchDownload(plan: DocumentDownloadPlan, launch: (WebView, Intent) -> Boolean): Boolean {
        val intent = DocumentDownloadActivity.prepare(view.context, plan)
            ?: run { plan.discard(); return reject(DownloadFailureReason.DOWNLOAD_BUSY) }
        val accepted = runCatching { launch(view, intent) }.getOrDefault(false)
        if (!accepted) { DocumentDownloadActivity.revoke(intent); notice(R.string.document_download_open_failed) }
        return accepted
    }

    private fun reject(reason: DownloadFailureReason): Boolean {
        notice(DownloadFailurePresentation.message(reason))
        return false
    }

    private fun notice(message: Int, duration: Int = Toast.LENGTH_LONG) {
        runCatching { Toast.makeText(view.context, message, duration).show() }
    }

    private fun stagingDirectory() = File(view.context.cacheDir, "browser-documents").apply { mkdirs() }

    internal fun browserCookies(): CookieLookup = SessionThirdPartyCookies.captureNativeCookieLookup(
        (view as? TrustedJuntaWebView)?.thirdPartyCookies,
    ) { url -> runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull() }

    /** Reads page state through evaluateJavascript; the main frame is the only one reachable. */
    private abstract inner class PageRead(val unavailable: DownloadFailureReason) {
        protected var cancelled = false
        abstract fun begin()
        open fun cancel() { cancelled = true; main.removeCallbacksAndMessages(this) }
        protected fun evaluate(script: String, result: (String?) -> Unit) {
            if (cancelled || closed) return
            try {
                view.evaluateJavascript(script) { value -> if (!cancelled && !closed) result(jsString(value)) }
            } catch (_: Exception) { cancel(); done(null) }
        }
        protected fun done(plan: DocumentDownloadPlan?, failure: DownloadFailureReason = unavailable) {
            finish(this, plan, failure)
        }
    }

    private sealed interface DataOutcome {
        class Ready(val staged: StagedDocument, val name: String?, val type: String?) : DataOutcome
        class Failed(val reason: DownloadFailureReason) : DataOutcome
    }

    private inner class DataRead(
        private val page: String,
        private val raw: String,
        private val disposition: String?,
        private val mimeType: String?,
        private val userAgent: String?,
    ) : PageRead(DownloadFailureReason.DOCUMENT_UNAVAILABLE) {
        private val worker: ExecutorService = Executors.newSingleThreadExecutor()
        private val cancelledFlag = AtomicBoolean(false)
        private val stagingDir = File(view.context.cacheDir, "browser-documents")

        override fun begin() {
            val started = runCatching {
                worker.execute {
                    val outcome = prepare()
                    main.post { complete(outcome) }
                }
            }.isSuccess
            if (!started) {
                worker.shutdown()
                done(null)
            }
        }

        override fun cancel() {
            super.cancel()
            cancelledFlag.set(true)
            worker.shutdownNow()
        }

        private fun complete(outcome: DataOutcome) {
            worker.shutdown()
            when (outcome) {
                is DataOutcome.Ready -> {
                    val stillSamePage = view.url?.substringBefore('#') == page.substringBefore('#')
                    when {
                        cancelled || closed -> outcome.staged.close()
                        !stillSamePage -> {
                            outcome.staged.close()
                            done(null, DownloadFailureReason.BLOB_OR_FRAME_UNAVAILABLE)
                        }
                        else -> done(
                            DocumentDownloadPlan.inline(page, outcome.staged, outcome.name, outcome.type, userAgent),
                        )
                    }
                }
                is DataOutcome.Failed -> if (!cancelled && !closed) done(null, outcome.reason)
            }
        }

        private fun prepare(): DataOutcome {
            if (cancelledFlag.get()) return DataOutcome.Failed(unavailable)
            var file: File? = null
            return try {
                if (!stagingDir.isDirectory && !stagingDir.mkdirs()) throw IOException("Staging unavailable")
                val created = StagedDocument.createFile(stagingDir)
                file = created
                val decoded = created.outputStream().buffered().use { output ->
                    DataUrlDocument.write(raw, output, active = { !cancelledFlag.get() })
                }
                val type = decoded.mimeType ?: mimeType
                val name = suggestedName("data:", disposition, type)
                val staged = StagedDocument(created, decoded.receipt.bytes, decoded.receipt.sha256)
                file = null
                DataOutcome.Ready(staged, name, type)
            } catch (failure: IOException) {
                DataOutcome.Failed(inlineReadFailure(failure))
            } catch (_: Exception) {
                DataOutcome.Failed(unavailable)
            } finally {
                file?.let(StagedDocument::abandon)
            }
        }
    }

    private inner class FormRead(
        private val page: String, private val url: String, private val name: String?,
        private val mimeType: String?, private val length: Long, private val userAgent: String?,
    ) : PageRead(DownloadFailureReason.UNSUPPORTED_POST_OR_UPLOAD) {
        private val formCookies = browserCookies()

        override fun begin() {
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.form(${JSONArray(listOf(url)).toString().removeSurrounding("[", "]")}) : null") { json ->
                when (val lookup = FormSubmission.fromPageRecord(json, url)) {
                    is FormSubmission.Lookup.Found -> {
                        val plan = DocumentDownloadPlan.create(page, url, name, mimeType, length, userAgent,
                            formCookies, lookup.submission, identityFor(url, "POST"))
                        if (plan == null) done(null, rejectedNetworkDownload(url, ObservedMethod.POST, length))
                        else done(plan)
                    }
                    FormSubmission.Lookup.HasFiles, FormSubmission.Lookup.Missing -> done(null)
                }
            }
        }
    }

    private inner class BlobRead(
        private val page: String, private val url: String, private val disposition: String?,
        private val mimeType: String?, private val userAgent: String?,
    ) : PageRead(DownloadFailureReason.BLOB_OR_FRAME_UNAVAILABLE) {
        private val id = UUID.randomUUID().toString()
        private val quotedUrl = JSONArray(listOf(url)).toString().removeSurrounding("[", "]")
        private val writer: ExecutorService = Executors.newSingleThreadExecutor()
        private val digest = MessageDigest.getInstance("SHA-256")
        private val deadline = System.nanoTime() + 60_000_000_000L
        private var file: File? = null
        private var output: java.io.OutputStream? = null
        private var written = 0L

        override fun begin() {
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.read($quotedUrl, '$id') : false") { started ->
                if (started == "true") poll() else fail(unavailable)
            }
        }

        private fun poll() {
            if (System.nanoTime() - deadline > 0) { fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE); return }
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.poll('$id', $quotedUrl) : 'missing'") { state ->
                when {
                    state == "pending" -> main.postDelayed({ if (!cancelled) poll() }, 150)
                    state == "too-large" -> fail(DownloadFailureReason.SIZE_LIMIT_EXCEEDED)
                    state != null && state.startsWith("ready:") -> ready(state)
                    else -> fail(unavailable)
                }
            }
        }

        private fun ready(state: String) {
            val parts = state.split(':')
            val size = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0 }
            val encoded = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 0 }
            val tooLarge = size != null && size > DocumentDownloadPlan.MAX_BYTES
            if (size == null || encoded == null || tooLarge) {
                fail(if (tooLarge) DownloadFailureReason.SIZE_LIMIT_EXCEEDED else unavailable)
                return
            }
            val type = parts.getOrNull(3)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                ?.takeIf { it.isNotEmpty() } ?: mimeType
            val label = parts.getOrNull(4)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
            val name = DownloadFileName.fromContentDisposition(disposition) ?: label ?: suggestedName(url, null, type)
            try {
                val created = StagedDocument.createFile(stagingDirectory())
                file = created; output = created.outputStream()
            } catch (_: Exception) { fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE); return }
            chunk(0, encoded, size, type, name)
        }

        private fun chunk(offset: Int, total: Int, size: Long, type: String?, name: String?) {
            if (offset >= total) { complete(size, type, name); return }
            if (System.nanoTime() - deadline > 0) { fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE); return }
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.chunk('$id', $offset, $CHUNK) : null") { data ->
                if (data.isNullOrEmpty()) { fail(unavailable); return@evaluate }
                onWriter {
                    val ok = try {
                        val bytes = Base64.getDecoder().decode(data)
                        if (written + bytes.size > size) throw IllegalStateException("Blob larger than announced")
                        checkNotNull(output).write(bytes); digest.update(bytes); written += bytes.size
                        true
                    } catch (_: Exception) { false }
                    main.post {
                        if (cancelled) return@post
                        if (ok) chunk(offset + data.length, total, size, type, name)
                        else fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE)
                    }
                }
            }
        }

        private fun complete(size: Long, type: String?, name: String?) {
            onWriter {
                val staged = try {
                    checkNotNull(output).close(); output = null
                    if (written != size) throw IllegalStateException("Blob length mismatch")
                    StagedDocument(checkNotNull(file), written, digest.digest().joinToString("") { "%02x".format(it) })
                } catch (_: Exception) { null }
                main.post {
                    if (staged != null) file = null
                    release()
                    when {
                        staged == null -> fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE)
                        cancelled -> staged.close()
                        else -> done(DocumentDownloadPlan.inline(page, staged, name, type, userAgent))
                    }
                }
            }
        }

        private fun fail(reason: DownloadFailureReason) { discardFile(); release(); done(null, reason) }

        override fun cancel() { super.cancel(); discardFile(); release() }

        private fun discardFile() {
            val target = file ?: return
            file = null
            onWriter { runCatching { output?.close() }; output = null; StagedDocument.abandon(target) }
        }

        private fun release() {
            if (writer.isShutdown) return
            runCatching { view.evaluateJavascript("$HANDLE_CHECK && ${DownloadPageScript.HANDLE}.done('$id')", null) }
            writer.shutdown()
        }

        /** Keeps file writes ordered; after shutdown the remaining cleanup runs directly. */
        private fun onWriter(block: () -> Unit) {
            try { writer.execute(block) } catch (_: java.util.concurrent.RejectedExecutionException) { block() }
        }
    }

    private companion object {
        fun suggestedName(url: String, disposition: String?, mimeType: String?): String? =
            DownloadFileName.fromContentDisposition(disposition)
                ?: runCatching { URLUtil.guessFileName(url, null, mimeType) }.getOrNull()

        const val HANDLE_CHECK = "(typeof ${DownloadPageScript.HANDLE} === 'object')"
        /** Base64 characters per evaluateJavascript round trip; a multiple of four. */
        const val CHUNK = 512 * 1024

        /** evaluateJavascript reports a JSON value: a quoted string, null, or a literal. */
        fun jsString(value: String?): String? = runCatching {
            when (val decoded = JSONArray("[$value]").opt(0)) {
                null, org.json.JSONObject.NULL -> null
                else -> decoded.toString()
            }
        }.getOrNull()
    }
}
