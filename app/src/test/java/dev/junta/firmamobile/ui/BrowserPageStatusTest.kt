package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserPageStatusTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun certificateRecoveryTakesPriorityOverBrowserRetry() {
        val state = mutableStateOf(
            BrowserPageStatusState(
                browserError = BrowserErrorCode.NETWORK_ERROR,
                clientCertPreferenceState = ClientCertPreferenceBarrierState.FAILED,
                compatibilityError = true,
                interactionNotice = "stale upload",
            ),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)

        rule.onNodeWithText("No se pudo preparar una sesión nueva de certificado. Vuelve a iniciar el acceso.")
            .assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Assertive)
        rule.onNodeWithText("stale upload", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle {
            assertEquals(listOf("recover"), events)
            state.value = BrowserPageStatusState(browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES)
        }

        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle {
            assertEquals(listOf("recover", "recover"), events)
            state.value = BrowserPageStatusState(browserError = BrowserErrorCode.NETWORK_ERROR)
        }

        rule.onNodeWithText("No se pudo conectar con el portal. Comprueba tu conexión e inténtalo de nuevo.")
            .assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle {
            assertEquals(listOf("recover", "recover", "reload"), events)
            state.value = BrowserPageStatusState(browserError = BrowserErrorCode.SSL_ERROR)
        }
        val tlsMessage = RuntimeEnvironment.getApplication().getString(R.string.wave31_tls_recovery_error)
        rule.onNodeWithText(tlsMessage).assertIsDisplayed()
    }

    @Test
    fun compatibilityNoticeSuppressesPageRetryAndStaleCertificateErrorRecovery() {
        val recovery = PortalErrorRecoveryPolicy.resolve(
            null, PortalNetworkCondition.FAILED, "GET", "https://sede.example/",
        )
        val state = mutableStateOf(
            BrowserPageStatusState(
                compatibilityError = true,
                browserError = BrowserErrorCode.NETWORK_ERROR,
                recovery = recovery,
                retryAllowed = true,
                dedicatedClientAuth = true,
                pageLoading = true,
                slowLoad = true,
                interactionNotice = "stale upload",
            ),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)
        val message = RuntimeEnvironment.getApplication().getString(R.string.browser_compatibility_error)
        rule.onNodeWithText(message).assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Assertive)
        rule.onNodeWithText("stale upload", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle {
            state.value = state.value.copy(browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES)
        }
        rule.onNodeWithText(message).assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }
    }

    @Test
    fun liveRecoveryOffersRetryOnlyForConfirmedGetNetworkFailures() {
        val url = "https://sede.example/"
        fun recoveryState(status: Int?, method: String?, ticket: String?): BrowserPageStatusState {
            val feedback = PortalErrorRecoveryPolicy.resolve(
                status, PortalNetworkCondition.FAILED, method, ticket,
            )
            return BrowserPageStatusState(
                browserError = if (status == null) BrowserErrorCode.NETWORK_ERROR else BrowserErrorCode.HTTP_ERROR,
                recovery = feedback,
                retryAllowed = feedback?.retryGetUrl != null,
            )
        }
        val state = mutableStateOf(recoveryState(403, "GET", url))
        val events = mutableListOf<String>()
        showStatus(state, events)
        rule.onNodeWithText("Puede que la sesión haya caducado", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { state.value = recoveryState(503, "GET", url) }
        rule.onNodeWithText("El portal no puede responder por el momento.", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { state.value = recoveryState(null, "POST", url) }
        rule.onNodeWithText("comprueba su estado", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { state.value = recoveryState(null, "GET", null) }
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { state.value = recoveryState(null, "GET", url) }
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle { assertEquals(listOf("reload"), events) }
    }

    @Test
    fun ordinaryLoadAndSlowNoticeKeepTheirConfirmedGetRetryRules() {
        val confirmedGet = requireNotNull(
            PortalErrorRecoveryPolicy.resolve(null, PortalNetworkCondition.FAILED, "GET", "https://sede.example/"),
        )
        val post = requireNotNull(
            PortalErrorRecoveryPolicy.resolve(null, PortalNetworkCondition.FAILED, "POST", null),
        )
        val loading = BrowserPageStatusState(pageLoading = true, slowLoad = true, recovery = confirmedGet)
        val slow = browserPageNoticePresentation(loading, null, "recovery", "slow")
        assertEquals(
            BrowserPageNoticePresentation("recovery", LiveRegionMode.Polite, BrowserPageNoticeAction.RETRY_SLOW),
            slow,
        )
        val failure = loading.copy(browserError = BrowserErrorCode.NETWORK_ERROR)
        val load = browserPageNoticePresentation(failure, "network", "recovery", "slow")
        assertEquals(
            BrowserPageNoticePresentation("recovery", LiveRegionMode.Assertive, BrowserPageNoticeAction.RETRY),
            load,
        )
        assertEquals(
            null,
            browserPageNoticePresentation(loading.copy(recovery = post), null, "recovery", "slow")?.action,
        )
        assertEquals(
            null,
            browserPageNoticePresentation(failure.copy(recovery = post), "network", "recovery", "slow")?.action,
        )
    }

    @Test
    fun dedicatedClientAuthNetworkFailureOffersPortalResetWithoutGetTicket() {
        val state = mutableStateOf(
            BrowserPageStatusState(
                browserError = BrowserErrorCode.NETWORK_ERROR,
                retryAllowed = false,
                dedicatedClientAuth = true,
            ),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle {
            assertEquals(listOf("reload"), events)
            state.value = state.value.copy(dedicatedClientAuth = false)
        }
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle {
            state.value = state.value.copy(
                dedicatedClientAuth = true, browserError = BrowserErrorCode.HTTP_ERROR,
            )
        }
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
    }

    @Test
    fun blankDocumentOffersPortalResetButHttpErrorsDoNotOfferImmediateRetry() {
        val state = mutableStateOf(
            BrowserPageStatusState(browserError = BrowserErrorCode.BLANK_DOCUMENT, retryAllowed = false),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle { assertEquals(listOf("reload"), events) }
        for (status in listOf(401, 403, 429) + (500..599)) {
            val recovery = PortalErrorRecoveryPolicy.resolve(
                status, PortalNetworkCondition.FAILED, "GET", "https://sede.example/",
            )
            assertEquals(null, recovery?.retryGetUrl)
            assertEquals(false, canReturnToPortalStart(BrowserErrorCode.HTTP_ERROR, true))
            if (status in listOf(401, 403, 429, 500, 503, 599)) {
                rule.runOnIdle {
                    state.value = BrowserPageStatusState(
                        browserError = BrowserErrorCode.HTTP_ERROR,
                        recovery = recovery,
                        retryAllowed = false,
                        dedicatedClientAuth = true,
                    )
                }
                rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
            }
        }
        rule.runOnIdle { assertEquals(listOf("reload"), events) }
    }

    @Test
    fun cleanupOutcomeRemovesPreviousErrorRetryAndUsesPoliteAnnouncement() {
        val state = mutableStateOf(BrowserPageStatusState(browserError = BrowserErrorCode.NETWORK_ERROR))
        val events = mutableListOf<String>()
        showStatus(state, events)

        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.runOnIdle {
            assertEquals(listOf("reload"), events)
            state.value = BrowserPageStatusState(globalClearResult = true)
        }

        rule.onNodeWithText("Se confirmó el borrado de los datos web guardados anteriormente.").assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Polite)
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertDoesNotExist()

        rule.runOnIdle { state.value = BrowserPageStatusState() }
        rule.onNodeWithTag(BROWSER_NOTICE_TAG).assertDoesNotExist()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("reload"), events) }
    }

    @Test
    fun clearingNoticeKeepsItsPriorityAndLoadingFollowsCurrentPreparation() {
        val state = mutableStateOf(
            BrowserPageStatusState(
                clientCertPreferenceState = ClientCertPreferenceBarrierState.CLEARING,
                interactionNotice = "stale upload",
                pageLoading = true,
                slowLoad = true,
            ),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)

        rule.onNodeWithText("Preparando una sesión nueva de certificado…").assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Polite)
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()

        rule.onNodeWithText("stale upload", substring = true).assertDoesNotExist()
        rule.runOnIdle {
            state.value = state.value.copy(
                compatibilityError = true,
                browserError = BrowserErrorCode.NETWORK_ERROR,
            )
        }
        rule.onNodeWithText("Preparando una sesión nueva de certificado…").assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Polite)
        rule.onNodeWithText("stale upload", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()

        rule.runOnIdle { state.value = BrowserPageStatusState(clientAuthPreparing = true) }
        rule.onNodeWithTag(BROWSER_NOTICE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertIsDisplayed()

        rule.runOnIdle { state.value = BrowserPageStatusState(pageLoading = true) }
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertIsDisplayed()

        rule.runOnIdle { state.value = BrowserPageStatusState() }
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }
    }

    @Test
    fun limitedSiteCleanupExplainsUnconfirmedDataWithoutRetry() {
        val state = mutableStateOf(
            BrowserPageStatusState(siteClearResult = SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE),
        )
        val events = mutableListOf<String>()
        showStatus(state, events)

        rule.onNodeWithText(
            "No se puede confirmar que se hayan borrado todos los datos de este sitio. Pueden quedar datos y cookies.",
        ).assertIsDisplayed()
        assertLiveRegion(LiveRegionMode.Assertive)
        rule.onNodeWithContentDescription("Reintentar").assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }
    }

    @Test
    fun automaticSessionClearNoticeNeverShowsUnpromptedLimitedWarningOrErasesManualNotice() {
        assertEquals(
            null,
            mergeAutomaticSessionClearNotice(null, SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE),
        )
        assertEquals(
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            mergeAutomaticSessionClearNotice(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            ),
        )
        assertEquals(
            SiteClearResult.FAILED,
            mergeAutomaticSessionClearNotice(null, SiteClearResult.FAILED),
        )
        assertEquals(
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            mergeAutomaticSessionClearNotice(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                SiteClearResult.FAILED,
            ),
        )
        for (result in ClientCertPreferenceClearResult.entries) {
            for (state in ClientCertPreferenceBarrierState.entries) {
                val expected = result != ClientCertPreferenceClearResult.SUPERSEDED ||
                    state != ClientCertPreferenceBarrierState.CLEARING
                assertEquals(expected, shouldReleasePreservedWebViewAfterClear(result, state))
            }
        }
    }

    @Test
    fun manualClearNoticesSurviveSameOriginCanonicalRedirectAndDismissOnOnwardNavigation() {
        val entry = "https://www.sevilla.org/ovweb/ov-web-certificado/index.xhtml?modo=Contribuyente"
        val redirectedEntry = "https://www.sevilla.org:443/ovweb/ov-web-certificado/login/login.xhtml"
        val onward = "https://pasarela.clave.gob.es/Proxy2/ServiceProvider"

        assertEquals(
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
            retainSiteClearNoticeOnNavigation(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                redirectedEntry,
                entry,
                suppressEntryAfterFailedSiteClear = false,
                retainingClearReload = true,
            ),
        )
        assertEquals(
            null,
            retainSiteClearNoticeOnNavigation(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                redirectedEntry,
                entry,
                suppressEntryAfterFailedSiteClear = false,
                retainingClearReload = false,
            ),
        )
        assertEquals(
            null,
            retainSiteClearNoticeOnNavigation(
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                onward,
                entry,
                suppressEntryAfterFailedSiteClear = false,
                retainingClearReload = true,
            ),
        )
        assertEquals(
            SiteClearResult.FAILED,
            retainSiteClearNoticeOnNavigation(
                SiteClearResult.FAILED,
                onward,
                entry,
                suppressEntryAfterFailedSiteClear = true,
                retainingClearReload = false,
            ),
        )
        assertEquals(
            true,
            retainGlobalClearNoticeOnNavigation(true, redirectedEntry, entry, retainingClearReload = true),
        )
        assertEquals(
            null,
            retainGlobalClearNoticeOnNavigation(true, onward, entry, retainingClearReload = true),
        )
        assertEquals(
            null,
            retainGlobalClearNoticeOnNavigation(true, redirectedEntry, entry, retainingClearReload = false),
        )
    }


    @Test
    fun clearReloadRetentionSurvivesIntermediateFinishesButDoesNotRearmAfterLeavingOrigin() {
        val entry = "https://sede.example/index"
        val first = "https://sede.example/login"
        val second = "https://SEDE.example:443/landing"
        val away = "https://other.example/landing"
        var retaining = true
        for (url in listOf(entry, first, first, second, second)) {
            retaining = retainClearReloadOnNavigation(retaining, url, entry)
            assertEquals(true, retaining)
            assertEquals(true, retainGlobalClearNoticeOnNavigation(true, url, entry, retaining))
        }
        retaining = retainClearReloadOnNavigation(retaining, away, entry)
        assertEquals(false, retaining)
        assertEquals(false, retainClearReloadOnNavigation(retaining, second, entry))
    }

    @Test
    fun seededNoticeAndInPlaceClientAuthTransitionInvariantsHoldAcrossCombinations() {
        val random = kotlin.random.Random(202612082)
        val origins = listOf(
            "https://ws104.juntadeandalucia.es",
            "https://www.sevilla.org",
            "https://sede.toledo.es:843",
            "https://pasarela.clave.gob.es",
        )
        repeat(64) {
            val entryOrigin = origins[random.nextInt(origins.size)]
            val nextOrigin = origins[random.nextInt(origins.size)]
            val entryUrl = "$entryOrigin/entry?s=${random.nextInt(99)}"
            val nextUrl = "$nextOrigin/next/${random.nextInt(99)}"
            val retaining = random.nextBoolean()
            val suppressed = random.nextBoolean()
            val notice = listOf(
                null,
                SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE,
                SiteClearResult.FAILED,
            )[random.nextInt(3)]
            val retained = retainSiteClearNoticeOnNavigation(notice, nextUrl, entryUrl, suppressed, retaining)
            if (notice == null) assertEquals(null, retained)
            if (notice != null && suppressed) assertEquals(notice, retained)
            if (notice != null && !suppressed && nextOrigin != entryOrigin) assertEquals(null, retained)

            val hasHandler = random.nextBoolean()
            val hasProceeded = random.nextBoolean()
            val isAuthFlowUrl = random.nextBoolean()
            val action = inPlaceClientAuthNavigationAction(hasHandler, hasProceeded, isAuthFlowUrl)
            val expected = when {
                !hasHandler -> InPlaceClientAuthNavigationAction.NONE
                hasProceeded && isAuthFlowUrl -> InPlaceClientAuthNavigationAction.CONTINUE_AUTH_FLOW
                hasProceeded -> InPlaceClientAuthNavigationAction.RETIRE_PRESERVING_WEBVIEW
                else -> InPlaceClientAuthNavigationAction.ABANDON
            }
            assertEquals(expected, action)
        }
    }

    @Test
    fun seededNoticePriorityAcrossTerminalAndLoadingStates() {
        val cases = listOf(BrowserPageStatusState()) +
            BrowserErrorCode.entries.map { BrowserPageStatusState(browserError = it) } +
            NavigationBlockReason.entries.map { BrowserPageStatusState(blockedReason = it) }
        val recoveries = listOf(
            null,
            PortalErrorRecoveryPolicy.resolve(null, PortalNetworkCondition.FAILED, "GET", "https://sede.example/"),
            PortalErrorRecoveryPolicy.resolve(null, PortalNetworkCondition.FAILED, "POST", null),
        )
        val flags = listOf(false, true)
        val interactions = listOf(null, "upload", "primary", "slow", "recovery")
        val matrix = cases
            .flatMap { base ->
                ClientCertPreferenceBarrierState.entries.map { base.copy(clientCertPreferenceState = it) }
            }
            .flatMap { base -> flags.map { base.copy(compatibilityError = it) } }
            .flatMap { base -> flags.map { base.copy(pageLoading = it) } }
            .flatMap { base -> flags.map { base.copy(slowLoad = it) } }
            .flatMap { base -> flags.map { base.copy(retryAllowed = it) } }
            .flatMap { base -> flags.map { base.copy(dedicatedClientAuth = it) } }
            .flatMap { base -> recoveries.map { base.copy(recovery = it) } }
            .flatMap { base -> interactions.map { base.copy(interactionNotice = it) } }
        matrix.shuffled(Random(2604)).forEach(::assertNoticeCase)
    }

    private fun assertNoticeCase(state: BrowserPageStatusState) {
        val error = state.browserError
        val certificateFailed = state.clientCertPreferenceState == ClientCertPreferenceBarrierState.FAILED
        val terminal = state.compatibilityError || state.blockedReason != null || error != null || certificateFailed
        val idle = state.clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE
        val slow = idle && state.pageLoading && state.slowLoad && !terminal
        val confirmedRetry = state.retryAllowed && (state.recovery == null || state.recovery.retryGetUrl != null)
        val recoveryText = if (state.recovery != null) "recovery" else null
        if (state.clientCertPreferenceState == ClientCertPreferenceBarrierState.CLEARING) {
            assertClearingNoticeCase(state, recoveryText)
            return
        }
        val primary = if (terminal) "primary" else null
        val expectedPrimary = if (idle && !state.compatibilityError &&
            error in listOf(BrowserErrorCode.NETWORK_ERROR, BrowserErrorCode.HTTP_ERROR) && recoveryText != null
        ) recoveryText else primary
        val expectedText = linkedSetOf<String>()
        expectedPrimary?.let { expectedText.add(it) }
        if (slow) expectedText.add(recoveryText ?: "slow")
        if (!terminal) state.interactionNotice?.let { expectedText.add(it) }
        val expectedAction = when {
            certificateFailed -> BrowserPageNoticeAction.RECOVER
            state.compatibilityError -> null
            error == BrowserErrorCode.CLIENT_CERT_PREFERENCES -> BrowserPageNoticeAction.RECOVER
            error == BrowserErrorCode.BLANK_DOCUMENT -> BrowserPageNoticeAction.RETRY
            error == BrowserErrorCode.NETWORK_ERROR && state.dedicatedClientAuth -> BrowserPageNoticeAction.RETRY
            error != null && confirmedRetry -> BrowserPageNoticeAction.RETRY
            slow && confirmedRetry -> BrowserPageNoticeAction.RETRY_SLOW
            else -> null
        }
        val actual = browserPageNoticePresentation(state, primary, recoveryText, "slow")
        if (expectedText.isEmpty()) {
            assertEquals(state.toString(), null, actual)
        } else {
            assertEquals(state.toString(), expectedText.joinToString("\n"), actual?.message)
            assertEquals(state.toString(), !terminal, actual?.informational)
            assertEquals(
                state.toString(),
                if (terminal) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                actual?.liveRegionMode,
            )
            assertEquals(state.toString(), expectedAction, actual?.action)
        }
    }

    private fun assertClearingNoticeCase(
        state: BrowserPageStatusState,
        recoveryText: String?,
    ) {
        val actual = browserPageNoticePresentation(state, "clearing", recoveryText, "slow")
        assertEquals(state.toString(), "clearing", actual?.message)
        assertEquals(state.toString(), true, actual?.informational)
        assertEquals(state.toString(), LiveRegionMode.Polite, actual?.liveRegionMode)
        assertEquals(state.toString(), null, actual?.action)
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun terminalFailureWithUploadFeedbackKeepsOneReadableRecoveryAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        val recovery = requireNotNull(
            PortalErrorRecoveryPolicy.resolve(null, PortalNetworkCondition.FAILED, "GET", "https://sede.example/"),
        )
        val label = RuntimeEnvironment.getApplication()
        val message = label.getString(recovery.issue.titleRes) + "\n" + label.getString(recovery.adviceRes)
        val upload = "Se ha seleccionado el documento para enviarlo al portal."
        val state = mutableStateOf(
            BrowserPageStatusState(
                browserError = BrowserErrorCode.NETWORK_ERROR,
                pageLoading = true,
                slowLoad = true,
                recovery = recovery,
                interactionNotice = upload,
            ),
        )
        val events = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    Column(Modifier.fillMaxWidth()) {
                        BrowserPageStatus(
                            state = state.value,
                            onRecoverClientCertPreferences = { events += "recover" },
                            onRetryBrowserError = { events += "reload" },
                            onRetrySlowLoad = { events += "slow" },
                            diagnosticUrl = "https://sede.example/",
                        )
                    }
                }
            }
        }
        assertLiveRegion(LiveRegionMode.Assertive)
        rule.onNodeWithText(upload, substring = true).assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertDoesNotExist()
        rule.onNodeWithText(label.getString(R.string.connectivity_diagnose)).assertIsDisplayed()
        rule.onNodeWithText(label.getString(R.string.wave19_browser_notice_expand)).performClick()
        val text = rule.onNodeWithText(message, useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.size)
        assertTrue(layouts.none { it.hasVisualOverflow })
        assertEquals(message.length, layouts.single().let { it.getLineEnd(it.lineCount - 1) })
        val retryLabel = label.getString(R.string.browser_retry)
        assertEquals(1, rule.onAllNodesWithContentDescription(retryLabel).fetchSemanticsNodes().size)
        val retry = rule.onNodeWithContentDescription(retryLabel).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val bannerBounds = rule.onNodeWithTag(BROWSER_NOTICE_TAG).getUnclippedBoundsInRoot()
        val retryBounds = retry.getUnclippedBoundsInRoot()
        val textBounds = text.getUnclippedBoundsInRoot()
        assertTrue(bannerBounds.right - bannerBounds.left <= 320.dp)
        assertTrue(textBounds.left >= bannerBounds.left && textBounds.right <= bannerBounds.right)
        assertTrue(retryBounds.left >= bannerBounds.left && retryBounds.right <= bannerBounds.right)
        assertTrue(retryBounds.bottom <= bannerBounds.bottom)
        retry.performClick()
        rule.runOnIdle {
            assertEquals(listOf("reload"), events)
            state.value = state.value.copy(clientCertPreferenceState = ClientCertPreferenceBarrierState.FAILED)
        }
        assertLiveRegion(LiveRegionMode.Assertive)
        rule.onNodeWithText(label.getString(R.string.connectivity_diagnose)).assertDoesNotExist()
        rule.onNodeWithContentDescription(retryLabel).performClick()
        rule.runOnIdle {
            assertEquals(listOf("reload", "recover"), events)
            state.value = BrowserPageStatusState(pageLoading = true, slowLoad = true, interactionNotice = upload)
        }
        assertLiveRegion(LiveRegionMode.Polite)
        rule.onNodeWithText(upload, substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription(retryLabel).performClick()
        rule.runOnIdle { assertEquals(listOf("reload", "recover", "slow"), events) }
    }

    private fun showStatus(state: State<BrowserPageStatusState>, events: MutableList<String>) {
        rule.setContent {
            JuntaFirmaTheme {
                Column {
                    BrowserPageStatus(
                        state = state.value,
                        onRecoverClientCertPreferences = { events += "recover" },
                        onRetryBrowserError = { events += "reload" },
                    )
                }
            }
        }
    }

    private fun assertLiveRegion(mode: LiveRegionMode) {
        rule.onNodeWithTag(BROWSER_NOTICE_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, mode))
    }
}
