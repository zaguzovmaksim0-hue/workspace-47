package dev.junta.firmamobile.errordecoder

import dev.junta.firmamobile.errordecoder.ErrorSource.SITE_TLS
import dev.junta.firmamobile.errordecoder.ErrorSource.WEBVIEW
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BrowserIssueTest {
    @Test
    fun subresourceErrorsCannotDiagnoseTheWholePage() {
        val expected = listOf(
            Issue.UNKNOWN, Issue.HOST_LOOKUP, Issue.LOGIN_METHOD, Issue.LOGIN_FAILED,
            Issue.PROXY_LOGIN, Issue.CONNECTION_FAILED, Issue.NETWORK_IO, Issue.TIMEOUT,
            Issue.REDIRECT_LOOP, Issue.UNSUPPORTED_SCHEME, Issue.TLS_HANDSHAKE, Issue.BAD_ADDRESS,
            Issue.FILE_UNREADABLE, Issue.FILE_MISSING, Issue.TOO_MANY_REQUESTS, Issue.UNSAFE_RESOURCE,
        )
        expected.forEachIndexed { index, issue ->
            val code = -1 - index
            assertNull(decodeWebViewFailure(code, isForMainFrame = false))
            assertSame(issue, decodeWebViewFailure(code, isForMainFrame = true))
            assertSame(issue, decodePortalError(WEBVIEW, code.toString()))
            assertSame(Issue.UNKNOWN, decodePortalError(SITE_TLS, code.toString()))
        }
        assertSame(Issue.TIMEOUT, decodePortalError(WEBVIEW, "ERROR_TIMEOUT"))
        assertSame(NextStep.CHECK_RECEIPT, Issue.TIMEOUT.nextStep)
        assertSame(Issue.UNKNOWN, decodePortalError(WEBVIEW, "-08"))
        assertSame(Issue.UNKNOWN, decodePortalError(WEBVIEW, "403"))
        assertSame(Issue.UNKNOWN, decodeWebViewFailure(Int.MIN_VALUE, isForMainFrame = true))
    }

    @Test
    fun tlsIsTheSiteCertificateNotAnInstructionToReplaceTheCitizenCertificate() {
        val expected = listOf(
            "SSL_NOTYETVALID" to Issue.SITE_FUTURE,
            "SSL_EXPIRED" to Issue.SITE_EXPIRED,
            "SSL_IDMISMATCH" to Issue.SITE_MISMATCH,
            "SSL_UNTRUSTED" to Issue.SITE_UNTRUSTED,
            "SSL_DATE_INVALID" to Issue.SITE_DATE,
            "SSL_INVALID" to Issue.SITE_INVALID,
        )
        expected.forEachIndexed { code, (name, issue) ->
            assertSame(issue, decodeSiteTlsFailure(code))
            assertSame(issue, decodePortalError(SITE_TLS, name))
            assertSame(NextStep.STOP_AT_SITE, issue.nextStep)
            assertSame(Issue.UNKNOWN, decodePortalError(WEBVIEW, code.toString()))
        }
        assertSame(Issue.UNKNOWN, decodeSiteTlsFailure(6))
        assertSame(Issue.UNKNOWN, decodeSiteTlsFailure(Int.MAX_VALUE))
        assertSame(Issue.UNKNOWN, decodePortalError(SITE_TLS, "SSL_MAX_ERROR"))
        assertSame(Issue.UNKNOWN, decodePortalError(SITE_TLS, "01"))
        assertSame(Issue.TLS_HANDSHAKE, decodePortalError(WEBVIEW, "ERROR_FAILED_SSL_HANDSHAKE"))
        assertSame(NextStep.STOP_AT_SITE, Issue.TLS_HANDSHAKE.nextStep)
        assertSame(NextStep.STOP_AT_SITE, Issue.UNSAFE_RESOURCE.nextStep)
    }
}
