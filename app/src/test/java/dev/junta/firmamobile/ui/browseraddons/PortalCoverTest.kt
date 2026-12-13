package dev.junta.firmamobile.ui.browseraddons

import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.ui.BrowserPageStatusState
import dev.junta.firmamobile.ui.PortalRecoveryFeedback
import dev.junta.firmamobile.ui.PortalRecoveryIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalCoverTest {
    @Test fun onlyActiveLoadingWithoutAnyHighPriorityNoticeCanBeMasked() {
        val loading = BrowserPageStatusState(pageLoading = true)
        assertTrue(loading.coverPermitted())
        for (error in BrowserErrorCode.entries) assertFalse(loading.copy(browserError = error).coverPermitted())
        for (barrier in ClientCertPreferenceBarrierState.entries) {
            assertEquals(
                barrier == ClientCertPreferenceBarrierState.IDLE,
                loading.copy(clientCertPreferenceState = barrier).coverPermitted(),
            )
        }
        listOf(
            loading.copy(pageLoading = false), loading.copy(slowLoad = true), loading.copy(compatibilityError = true),
            loading.copy(dedicatedClientAuth = true), loading.copy(clientAuthPreparing = true),
            loading.copy(interactionNotice = "message"),
        ).forEach { assertFalse(it.coverPermitted()) }
    }

    @Test fun observedFailuresCanOnlyAddSafeAdviceNotInferACauseOrReplaceAWarning() {
        val error = BrowserPageStatusState(browserError = BrowserErrorCode.SSL_ERROR)
        assertEquals(R.string.v15_portal_error_secure, error.liveDiagnostic())
        assertNull(error.copy(clientCertPreferenceState = ClientCertPreferenceBarrierState.FAILED).liveDiagnostic())
        assertNull(error.copy(dedicatedClientAuth = true).liveDiagnostic())
        assertNull(error.copy(compatibilityError = true).liveDiagnostic())
        assertNull(error.copy(browserError = BrowserErrorCode.HTTP_ERROR).liveDiagnostic())
        val timeout = PortalRecoveryFeedback(PortalRecoveryIssue.TIMEOUT, R.string.wave13_recovery_check_receipt, null)
        val failed = error.copy(browserError = BrowserErrorCode.NETWORK_ERROR, recovery = timeout)
        assertNull(failed.liveDiagnostic())
        val read = failed.copy(recovery = timeout.copy(retryGetUrl = "https://example.invalid/"))
        // Timeouts do not prove a failed submission. Preserve the receipt-first advice.
        assertEquals(R.string.v15_portal_error_receipt, read.liveDiagnostic())
        assertEquals(R.string.v15_portal_error_network, failed.copy(recovery = null).liveDiagnostic())
    }
}
