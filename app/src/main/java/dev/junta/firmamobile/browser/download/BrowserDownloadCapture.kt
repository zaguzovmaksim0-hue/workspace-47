package dev.junta.firmamobile.browser.download

import android.content.Context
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
        private val writer = BlobWriter(view.context) {
            main.post { if (!cancelled) fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE) }
        }
        private val deadline = System.nanoTime() + 60_000_000_000L

        override fun begin() {
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.read($quotedUrl, '$id') : false") { started ->
                if (started == "true") poll() else fail(unavailable)
            }
        }

        private fun withinDeadline(): Boolean {
            val samePage = view.url?.substringBefore('#') == page.substringBefore('#')
            val current = !cancelled && !closed && pending === this
            if (current && samePage && System.nanoTime() - deadline < 0) return true
            fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE)
            return false
        }

        private fun retry(delay: Long, action: () -> Unit) {
            main.postAtTime({ if (!cancelled) action() }, this, android.os.SystemClock.uptimeMillis() + delay)
        }

        private fun poll() {
            if (!withinDeadline()) return
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.poll('$id', $quotedUrl) : 'missing'") { state ->
                when {
                    state == "pending" -> retry(150, ::poll)
                    state == "too-large" -> fail(DownloadFailureReason.SIZE_LIMIT_EXCEEDED)
                    state != null && state.startsWith("ready:") -> ready(state)
                    else -> fail(unavailable)
                }
            }
        }

        private fun ready(state: String) {
            val parts = state.split(':', limit = 4)
            val size = parts.getOrNull(1)?.toLongOrNull()
            if (size != null && size > DocumentDownloadPlan.MAX_BYTES) {
                fail(DownloadFailureReason.SIZE_LIMIT_EXCEEDED)
                return
            }
            if (parts.size != 4 || size == null || size <= 0) {
                // Empty receipts cannot be presented by the existing ticket contract.
                fail(DownloadFailureReason.DOCUMENT_UNAVAILABLE)
                return
            }
            val type = decodeLabel(parts[2]) ?: mimeType
            val name = DownloadFileName.fromContentDisposition(disposition) ?: decodeLabel(parts[3])
                ?: suggestedName(url, null, type)
            val metadata = BlobMetadata(size, type, name)
            writer.submit {
                writer.staging.open(size)
                main.post { if (!cancelled) chunk(0, metadata) }
            }
        }

        private fun chunk(offset: Long, metadata: BlobMetadata) {
            if (!withinDeadline()) return
            if (offset == metadata.size) {
                writer.submit {
                    val prepared = writer.prepare(page, metadata, userAgent)
                    main.post {
                        if (!cancelled && !closed) {
                            if (prepared == null) fail(DownloadFailureReason.DOWNLOAD_BUSY) else present(prepared)
                        }
                    }
                }
                return
            }
            val length = BlobChunkProtocol.length(offset, metadata.size)
            evaluate("$HANDLE_CHECK ? ${DownloadPageScript.HANDLE}.chunk('$id', $offset, $length) : null") { data ->
                when {
                    data == "pending" -> retry(CHUNK_POLL_MILLIS) { chunk(offset, metadata) }
                    data == null -> fail(unavailable)
                    else -> writer.submit {
                        writer.staging.append(data)
                        main.post { if (!cancelled) chunk(offset + length, metadata) }
                    }
                }
            }
        }

        private fun present(intent: Intent) {
            if (cancelled || closed || !withinDeadline()) return
            if (!view.isAttachedToWindow || !view.isShown || !runCatching(canRespond).getOrDefault(false)) {
                fail(DownloadFailureReason.DOWNLOAD_BUSY)
                return
            }
            main.removeCallbacksAndMessages(this)
            pending = null
            releasePage()
            val launch = launcher
            val accepted = launch != null && runCatching { launch(view, intent) }.getOrDefault(false)
            writer.stop(revoke = !accepted)
            if (!accepted) notice(R.string.document_download_open_failed)
        }

        private fun fail(reason: DownloadFailureReason) {
            cancel()
            done(null, reason)
        }

        override fun cancel() {
            if (cancelled) return
            super.cancel()
            writer.stop(revoke = true)
            releasePage()
        }

        private fun releasePage() {
            runCatching { view.evaluateJavascript("$HANDLE_CHECK && ${DownloadPageScript.HANDLE}.done('$id')", null) }
        }
    }

    /** All staging and ticket preparation/abandonment happens on this serial executor. */
    private class BlobWriter(private val context: Context, private val failed: () -> Unit) {
        private val executor = Executors.newSingleThreadExecutor()
        private val stopped = AtomicBoolean()
        val staging by lazy { BlobChunkStaging(File(context.cacheDir, "browser-documents"), stopped) }
        private var ticket: Intent? = null

        fun submit(block: () -> Unit) {
            if (stopped.get()) return
            executor.execute {
                if (!stopped.get()) runCatching(block).onFailure { failed() }
            }
        }

        fun prepare(page: String, metadata: BlobMetadata, userAgent: String?): Intent? {
            val staged = staging.finish()
            val plan = runCatching {
                DocumentDownloadPlan.inline(page, staged, metadata.name, metadata.type, userAgent)
            }.getOrElse { staged.close(); throw it }
            checkNotNull(plan)
            if (stopped.get()) { plan.discard(); return null }
            ticket = runCatching { DocumentDownloadActivity.prepare(context, plan) }
                .getOrElse { plan.discard(); throw it }
            if (ticket == null) plan.discard()
            return ticket
        }

        fun stop(revoke: Boolean) {
            if (!stopped.compareAndSet(false, true)) return
            executor.execute {
                staging.close()
                if (revoke) ticket?.let(DocumentDownloadActivity::revoke)
                ticket = null
            }
            executor.shutdown()
        }
    }

    private class BlobMetadata(val size: Long, val type: String?, val name: String?)

    private companion object {
        fun suggestedName(url: String, disposition: String?, mimeType: String?): String? =
            DownloadFileName.fromContentDisposition(disposition)
                ?: runCatching { URLUtil.guessFileName(url, null, mimeType) }.getOrNull()

        const val CHUNK_POLL_MILLIS = 10L
        const val HANDLE_CHECK = "(typeof ${DownloadPageScript.HANDLE} === 'object')"
        fun decodeLabel(value: String): String? = runCatching { URLDecoder.decode(value, "UTF-8") }
            .getOrNull()?.takeIf { it.isNotEmpty() }

        /** evaluateJavascript reports a JSON value: a quoted string, null, or a literal. */
        fun jsString(value: String?): String? = runCatching {
            when (val decoded = JSONArray("[$value]").opt(0)) {
                null, org.json.JSONObject.NULL -> null
                else -> decoded.toString()
            }
        }.getOrNull()
    }
}

/** A callback is valid only for the next exact byte range of the announced Blob. */
internal object BlobChunkProtocol {
    fun length(offset: Long, size: Long): Int {
        require(size in 0..DocumentDownloadPlan.MAX_BYTES && offset in 0..size)
        return minOf(DownloadPageScript.CHUNK_BYTES.toLong(), size - offset).toInt()
    }

    private const val FIELD_COUNT = 4
    private const val BASE64_INPUT_GROUP = 3
    private const val BASE64_OUTPUT_GROUP = 4

    fun decode(callback: String, offset: Long, size: Long): ByteArray {
        val length = length(offset, size)
        require(length > 0)
        val parts = callback.split(':', limit = FIELD_COUNT)
        require(parts.size == FIELD_COUNT && parts[0] == "chunk")
        require(parts[1] == offset.toString() && parts[2] == length.toString())
        val encoded = parts.last()
        require(encoded.length == ((length + BASE64_INPUT_GROUP - 1) / BASE64_INPUT_GROUP) * BASE64_OUTPUT_GROUP)
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size == length && Base64.getEncoder().encodeToString(bytes) == encoded)
        return bytes
    }
}

/** Writer-confined ownership; cancellation is visible even while open/write is in flight. */
internal class BlobChunkStaging(private val directory: File, private val stopped: AtomicBoolean) : AutoCloseable {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var file: File? = null
    private var output: java.io.OutputStream? = null
    private var size = -1L
    private var written = 0L

    fun open(expected: Long) {
        check(size == -1L && !stopped.get())
        require(expected in 0..DocumentDownloadPlan.MAX_BYTES)
        size = expected
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Staging unavailable")
        val created = StagedDocument.createFile(directory)
        file = created
        output = created.outputStream().buffered()
        check(!stopped.get())
    }

    fun append(callback: String) {
        check(!stopped.get())
        val bytes = BlobChunkProtocol.decode(callback, written, size)
        checkNotNull(output).write(bytes)
        digest.update(bytes)
        written += bytes.size
        check(!stopped.get())
    }

    fun finish(): StagedDocument {
        check(!stopped.get() && written == size)
        checkNotNull(output).close()
        output = null
        check(!stopped.get())
        val staged = StagedDocument(checkNotNull(file), written, digest.digest().joinToString("") { "%02x".format(it) })
        file = null
        return staged
    }

    override fun close() {
        runCatching { output?.close() }
        output = null
        file?.let(StagedDocument::abandon)
        file = null
    }
}
