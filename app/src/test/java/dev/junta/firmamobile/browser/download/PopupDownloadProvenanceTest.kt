package dev.junta.firmamobile.browser.download

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupDownloadProvenanceTest {
    private enum class Flow(val allowed: Boolean = false) {
        DIRECT(true), REDIRECT(true), BLANK_THEN_GET(true), UNOBSERVED_REDIRECT, UNKNOWN, POST,
        POST_THEN_GET, OTHER_METHOD, EXPIRED, CLOCK_REVERSED, WRONG_OWNER, WRONG_EPOCH, CLOSED,
        BACKGROUND, NEW_NAVIGATION, DIFFERENT_TARGET, HTTP, PRIVATE_HOST, WRONG_ORIGIN_PAGE,
        CONFLICTING_POST, CONFLICTING_OTHER, CONSUMED, MISSING_EPOCH,
    }

    /** Stratified, reproducible: every flow is exercised 64 times with distinct
     * request paths, query strings, owner objects, epochs, and elapsed times. */
    @Test
    fun seededPopupAndCaptureAdmissionProperties() {
        val random = Random(65209)
        repeat(64) {
            for (flow in Flow.entries.shuffled(random)) verifyFlow(flow, random)
        }
    }

    private fun verifyFlow(flow: Flow, random: Random) {
        val owner = Any()
        val epoch = random.nextLong(1, Long.MAX_VALUE)
        val origin = "https://sede.synthetic.example"
        val first = "$origin/registro?ticket=${random.nextInt()}"
        val target = "$origin/justificante.pdf?id=${random.nextInt()}"
        var now = random.nextLong(1, 1_000_000_000L)
        val born = now
        val record = PopupDownloadProvenance<Any>("$origin/tramite#paso", epoch) { now }
        assertTrue(record.bind(owner))
        now += random.nextLong(PopupDownloadProvenance.TTL_NANOS)
        val requestTarget = when (flow) {
            Flow.HTTP -> "http://sede.synthetic.example/justificante.pdf"
            Flow.PRIVATE_HOST -> "https://127.0.0.1/justificante.pdf"
            else -> target
        }
        observeFlow(flow, record, owner, first, requestTarget)
        now = when (flow) {
            Flow.EXPIRED -> born + PopupDownloadProvenance.TTL_NANOS
            Flow.CLOCK_REVERSED -> born - 1
            else -> now
        }
        if (flow == Flow.CONSUMED) assertEquals(origin, record.consume(owner, epoch, target))
        val page = pageFor(flow, random)
        val method = methodFor(flow)
        val currentEpoch = epochFor(flow, epoch)
        val currentOwner = if (flow == Flow.WRONG_OWNER) Any() else owner
        val offered = resolveBrowserDownloadSource(page, method) {
            record.consume(currentOwner, currentEpoch, requestTarget)
        }
        assertEquals(flow.name, flow.allowed, offered != null)
        if (offered != null) {
            assertEquals(origin, offered.page)
            assertTrue(offered.fromPopup)
            assertEquals(BrowserDownloadRoute.GET, selectBrowserDownloadRoute(requestTarget, offered.method))
            assertNull(record.consume(owner, epoch, requestTarget))
        }
    }

    private fun pageFor(flow: Flow, random: Random): String? = when {
        flow == Flow.WRONG_ORIGIN_PAGE -> "file:///data/local/tmp/a"
        random.nextBoolean() -> null
        else -> "about:blank"
    }

    private fun methodFor(flow: Flow): ObservedMethod? = when (flow) {
        Flow.CONFLICTING_POST -> ObservedMethod.POST
        Flow.CONFLICTING_OTHER -> ObservedMethod.OTHER
        else -> null
    }

    private fun epochFor(flow: Flow, epoch: Long): Long? = when (flow) {
        Flow.WRONG_EPOCH -> epoch - 1
        Flow.MISSING_EPOCH -> null
        else -> epoch
    }

    private fun observeFlow(
        flow: Flow,
        record: PopupDownloadProvenance<Any>,
        owner: Any,
        first: String,
        target: String,
    ) {
        when (flow) {
            Flow.UNKNOWN -> Unit
            Flow.POST -> record.observe(owner, target, "POST", false)
            Flow.OTHER_METHOD -> record.observe(owner, target, "HEAD", false)
            Flow.POST_THEN_GET -> {
                record.observe(owner, first, "POST", false)
                record.observe(owner, target, "GET", true)
            }
            Flow.REDIRECT -> {
                record.observe(owner, first, "GET", false)
                record.observe(owner, target, "GET", true)
            }
            Flow.BLANK_THEN_GET -> {
                record.observe(owner, "about:blank", "GET", false)
                record.observe(owner, target, "GET", false)
            }
            Flow.UNOBSERVED_REDIRECT, Flow.DIFFERENT_TARGET -> record.observe(owner, first, "GET", false)
            Flow.NEW_NAVIGATION -> {
                record.observe(owner, first, "GET", false)
                record.observe(owner, target, "GET", false)
            }
            Flow.CLOSED, Flow.BACKGROUND -> {
                record.observe(owner, target, "GET", false)
                record.invalidate()
            }
            else -> record.observe(owner, target, "GET", false)
        }
    }

    @Test
    fun directJustificanteWithBlankViewUsesExactOpenerOriginWithoutReplayingPost() {
        val child = Any()
        val target = "https://sede.synthetic.example/registro/descargarJustificante?csv=synthetic"
        val provenance = PopupDownloadProvenance<Any>("https://sede.synthetic.example:443/registro/firmar", 42)
        assertTrue(provenance.bind(child))
        provenance.observe(child, target, "GET", false)
        val source = resolveBrowserDownloadSource("about:blank", null) { provenance.consume(child, 42, target) }
        assertNotNull(source)
        val captured = checkNotNull(source)
        assertEquals("https://sede.synthetic.example", captured.page)
        assertEquals(ObservedMethod.GET, captured.method)
        assertNull(resolveBrowserDownloadSource(null, null) { provenance.consume(child, 42, target) })
    }

    @Test
    fun gatewayRedirectRequiresEvidenceOfFinalPdfAndPreservesOpenerOrigin() {
        val child = Any()
        val origin = "https://registro.synthetic.example:8443"
        val gateway = "https://documentos.synthetic.example/validar"
        val pdf = "https://documentos.synthetic.example/recibo.pdf"
        val record = PopupDownloadProvenance<Any>("$origin/solicitud", 2)
        assertTrue(record.bind(child))
        record.observe(child, gateway, "GET", false)
        record.observe(child, pdf, "GET", true)
        val source = resolveBrowserDownloadSource(null, null) { record.consume(child, 2, pdf) }
        assertEquals(origin, source?.page)
        assertEquals(ObservedMethod.GET, source?.method)
    }

    @Test
    fun invalidatedOrExpiredRecordCannotBindAgain() {
        var time = 0L
        val expired = PopupDownloadProvenance<Any>("https://sede.synthetic.example", 1) { time }
        time = PopupDownloadProvenance.TTL_NANOS
        assertFalse(expired.bind(Any()))
        val closed = PopupDownloadProvenance<Any>("https://sede.synthetic.example", 1)
        closed.invalidate()
        assertFalse(closed.bind(Any()))
    }

    @Test
    fun fallbackCookieLookupIsBoundToExactOriginOnEveryHop() {
        val source = BrowserDownloadSource("https://sede.synthetic.example", ObservedMethod.GET, fromPopup = true)
        assertTrue(source.allowsBrowserCookiesAt("https://sede.synthetic.example/justificante"))
        assertTrue(source.allowsBrowserCookiesAt("https://sede.synthetic.example:443/redirect"))
        assertFalse(source.allowsBrowserCookiesAt("https://documentos.synthetic.example/recibo"))
        assertFalse(source.allowsBrowserCookiesAt("https://sede.synthetic.example:8443/recibo"))
        assertFalse(source.allowsBrowserCookiesAt("http://sede.synthetic.example/recibo"))
    }

    @Test
    fun settledPageRetainsOrdinaryRouteAndDoesNotUseOpener() {
        val page = "https://sede.synthetic.example/resultado"
        val source = resolveBrowserDownloadSource(page, ObservedMethod.POST) { error("must not use popup") }
        assertEquals(page, source?.page)
        assertEquals(ObservedMethod.POST, source?.method)
        assertFalse(checkNotNull(source).fromPopup)
    }
}
