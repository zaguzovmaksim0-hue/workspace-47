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
        CROSS_INITIAL, CROSS_REDIRECT, REDIRECT_BACK, FIRST_REDIRECT, SAME_URL_RESTART, PAGE_STARTED,
        DUPLICATE_INTERCEPT, PORT_CHANGE, OVERRIDE_INTERCEPT(true), OVERRIDE_ONLY, OVERRIDE_THEN_REDIRECT,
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
            Flow.CROSS_REDIRECT -> target.replace("sede.synthetic", "other.synthetic")
            Flow.PORT_CHANGE -> target.replace(".example/", ".example:8443/")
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
        val offered = withPopupDownloadAttempt(record::invalidate) {
            resolveBrowserDownloadSource(page, method) {
                record.consume(currentOwner, currentEpoch, requestTarget)
            }
        }
        assertEquals(flow.name, flow.allowed, offered != null)
        if (offered != null) {
            assertEquals(origin, offered.page)
            assertTrue(offered.fromPopup)
            assertEquals(BrowserDownloadRoute.GET, selectBrowserDownloadRoute(requestTarget, offered.method))
            assertNull(record.consume(owner, epoch, requestTarget))
        } else {
            assertFalse(record.bind(owner))
            record.observe(owner, target, "GET", false)
            assertNull(record.consume(owner, epoch, target))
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
            Flow.CROSS_INITIAL -> {
                record.intercept(owner, "https://other.synthetic.example/first", "GET", false)
                record.intercept(owner, target, "GET", false)
            }
            Flow.CROSS_REDIRECT, Flow.REDIRECT_BACK, Flow.PORT_CHANGE -> {
                record.intercept(owner, first, "GET", false)
                val foreign = if (flow == Flow.REDIRECT_BACK) "https://other.synthetic.example/redirect" else target
                record.observe(owner, foreign, "GET", true)
                if (flow == Flow.REDIRECT_BACK) record.observe(owner, target, "GET", true)
            }
            Flow.FIRST_REDIRECT -> record.observe(owner, target, "GET", true)
            Flow.SAME_URL_RESTART -> {
                record.observe(owner, target, "GET", false)
                record.observe(owner, target, "GET", false)
            }
            Flow.PAGE_STARTED -> {
                record.intercept(owner, target, "GET", false)
                record.pageStarted(owner, target)
                record.intercept(owner, target, "GET", false)
            }
            Flow.DUPLICATE_INTERCEPT -> {
                record.intercept(owner, target, "GET", false)
                record.intercept(owner, target, "GET", false)
            }
            Flow.OVERRIDE_INTERCEPT -> {
                record.observe(owner, target, "GET", false)
                record.intercept(owner, target, "GET", false)
            }
            Flow.OVERRIDE_ONLY -> record.observe(owner, target, "GET", false)
            Flow.OVERRIDE_THEN_REDIRECT -> {
                record.observe(owner, first, "GET", false)
                record.observe(owner, target, "GET", true)
            }
            Flow.REDIRECT -> {
                record.intercept(owner, first, "GET", false)
                record.observe(owner, target, "GET", true)
            }
            Flow.BLANK_THEN_GET -> {
                record.observe(owner, "about:blank", "GET", false)
                record.intercept(owner, target, "GET", false)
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
            else -> record.intercept(owner, target, "GET", false)
        }
    }

    @Test
    fun directJustificanteWithBlankViewUsesExactOpenerOriginWithoutReplayingPost() {
        val child = Any()
        val target = "https://sede.synthetic.example/registro/descargarJustificante?csv=synthetic"
        val provenance = PopupDownloadProvenance<Any>("https://sede.synthetic.example:443/registro/firmar", 42)
        assertTrue(provenance.bind(child))
        provenance.intercept(child, target, "GET", false)
        val source = resolveBrowserDownloadSource("about:blank", null) { provenance.consume(child, 42, target) }
        assertNotNull(source)
        val captured = checkNotNull(source)
        assertEquals("https://sede.synthetic.example", captured.page)
        assertEquals(ObservedMethod.GET, captured.method)
        assertNull(resolveBrowserDownloadSource(null, null) { provenance.consume(child, 42, target) })
    }

    @Test
    fun crossOriginGatewayCannotGrantAdmissionEvenWithFinalPdfEvidence() {
        val child = Any()
        val origin = "https://registro.synthetic.example:8443"
        val gateway = "https://documentos.synthetic.example/validar"
        val pdf = "https://documentos.synthetic.example/recibo.pdf"
        val record = PopupDownloadProvenance<Any>("$origin/solicitud", 2)
        assertTrue(record.bind(child))
        record.observe(child, gateway, "GET", false)
        record.observe(child, pdf, "GET", true)
        assertNull(resolveBrowserDownloadSource(null, null) { record.consume(child, 2, pdf) })
        assertFalse(record.bind(child))
    }

    @Test
    fun sameOriginAttachmentAfter302UsesNativeOverrideInterceptRedirectSequence() {
        val child = Any()
        val origin = "https://registro.synthetic.example"
        val initial = "$origin/validar"
        val pdf = "$origin/recibo.pdf"
        val record = PopupDownloadProvenance<Any>(origin, 2)
        assertTrue(record.bind(child))
        record.pageStarted(child, "about:blank")
        record.observe(child, initial, "GET", false)
        record.intercept(child, initial, "GET", false)
        // shouldInterceptRequest is not called for subsequent redirect URLs.
        record.observe(child, pdf, "GET", true)
        val source = withPopupDownloadAttempt(record::invalidate) {
            resolveBrowserDownloadSource(null, null) { record.consume(child, 2, pdf) }
        }
        assertEquals(origin, source?.page)
        assertTrue(checkNotNull(source).allowsBrowserCookiesAt(pdf))
        assertNull(record.consume(child, 2, pdf))
    }

    @Test
    fun post307AndRedirectBackNeverRecoverAdmission() {
        val child = Any()
        val origin = "https://registro.synthetic.example"
        val initial = "$origin/validar"
        val pdf = "$origin/recibo.pdf"
        for (method in listOf("POST", "GET")) {
            val record = PopupDownloadProvenance<Any>(origin, 2)
            assertTrue(record.bind(child))
            record.intercept(child, initial, method, false)
            val redirect = if (method == "POST") "$origin/307" else "https://other.synthetic.example/302"
            record.observe(child, redirect, method, true)
            record.observe(child, pdf, "GET", true)
            assertNull(resolveBrowserDownloadSource(null, null) { record.consume(child, 2, pdf) })
            assertFalse(record.bind(child))
        }
    }

    @Test
    fun rejectedBusyNullHiddenUnattachedOrInvalidListenerCannotLeaveReusableEvidence() {
        val origin = "https://registro.synthetic.example"
        val pdf = "$origin/recibo.pdf"
        for (rejection in listOf("busy", "null", "hidden", "unattached", "invalid")) {
            val child = Any()
            val record = PopupDownloadProvenance<Any>(origin, 2)
            assertTrue(record.bind(child))
            record.intercept(child, pdf, "GET", false)
            assertFalse(rejection, withPopupDownloadAttempt(record::invalidate) { false })
            record.observe(child, pdf, "GET", false)
            assertNull(rejection, record.consume(child, 2, pdf))
            assertFalse(record.bind(child))
        }
    }

    @Test
    fun pageStartedOrFirstRedirectCannotAuthorizeAnAttachment() {
        val origin = "https://registro.synthetic.example"
        val pdf = "$origin/recibo.pdf"
        val child = Any()
        for (firstRedirect in listOf(true, false)) {
            val record = PopupDownloadProvenance<Any>(origin, 2)
            assertTrue(record.bind(child))
            record.observe(child, pdf, "GET", firstRedirect)
            if (!firstRedirect) record.pageStarted(child, pdf)
            record.intercept(child, pdf, "GET", false)
            assertNull(record.consume(child, 2, pdf))
        }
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
        for (foreign in listOf(
            "https://documentos.synthetic.example/recibo",
            "https://sede.synthetic.example:8443/recibo",
            "http://sede.synthetic.example/recibo",
        )) {
            val scope = BrowserDownloadSource(source.page, ObservedMethod.GET, fromPopup = true)
            assertFalse(scope.allowsBrowserCookiesAt(foreign))
            assertFalse(scope.allowsBrowserCookiesAt("https://sede.synthetic.example/redirect-back"))
        }
    }

    @Test
    fun settledPageRetainsOrdinaryRouteAndDoesNotUseOpener() {
        val page = "https://sede.synthetic.example/resultado"
        val child = Any()
        val record = PopupDownloadProvenance<Any>(page, 2)
        assertTrue(record.bind(child))
        record.intercept(child, page, "GET", false)
        val source = withPopupDownloadAttempt(record::invalidate) {
            resolveBrowserDownloadSource(page, ObservedMethod.POST) { error("must not use popup") }
        }
        assertNull(record.consume(child, 2, page))
        assertEquals(page, source?.page)
        assertEquals(ObservedMethod.POST, source?.method)
        assertFalse(checkNotNull(source).fromPopup)
    }
}
