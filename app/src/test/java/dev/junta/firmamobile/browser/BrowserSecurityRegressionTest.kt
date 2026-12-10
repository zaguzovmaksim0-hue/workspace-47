package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfileRegistry
import dev.junta.firmamobile.profile.TrustMode
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.SigningContext
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.ui.BrowserAdmission
import dev.junta.firmamobile.ui.BrowserOperation
import dev.junta.firmamobile.ui.BrowserOperationState
import java.io.File
import java.time.Instant
import java.util.Base64
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserProfileSecurityRegressionTest {
    private val qaRegistry = SiteProfileRegistry(
        BuiltInSiteProfiles.catalog,
        BuildTrustPolicy.QA,
    )

    @Test
    fun selectedServiceIsNotUsedAsTheEffectiveTopLevelSecurityProfile() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        assertTrue(
            "BrowserScreen must keep catalog selection separate from effective trust state",
            "selectedServiceId" in source && "effectiveTopLevelProfileId" in source,
        )
        assertFalse(
            "The catalog-selected profile must not be injected directly into the bridge/client",
            "activeProfileId = { profileId }" in source,
        )
    }

    @Test
    fun browserAndBridgePoliciesAreConstructedWithTheSelectedProfile() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val bridgeSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/WebMessageBridge.kt",
        )
        val activitySource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )

        assertTrue("Browser URL policy must be profile-scoped", "selectedProfileId = selectedServiceId" in screenSource)
        assertTrue("Navigation policy must be profile-scoped",
            "JuntaNavigationPolicy(selectedServiceId)" in screenSource)
        assertTrue("WebView client must receive the scoped policy",
            "navigationPolicy = navigationPolicy" in screenSource)
        assertTrue("Bridge must receive the selected profile", "profileId = selectedServiceId" in screenSource)
        assertTrue("Bridge origin rules must be profile-scoped", "webMessageOriginRules(profileId)" in bridgeSource)
        assertFalse("Bridge must not use the global origin-rule union",
            "JuntaOriginPolicy.webMessageOriginRules," in bridgeSource)
        assertTrue("Signing coordinator origin must be selected-profile scoped", "signingOriginFor(" in activitySource)
    }

    @Test
    fun crossProfileNavigationCannotRebindTheSelectedSecurityProfile() {
        val invalidations = mutableListOf<BrowserTransitionReason>()
        val junta = profile("junta-andalucia")
        val redSara = profile("reg-age-redsara")
        val controller = BrowserTrustController(
            BrowserUrlPolicy(qaRegistry, junta.profileId),
            SensitiveFlowInvalidator(invalidations::add),
        )

        val initial = controller.navigate(junta.startUrl.toASCIIString())
        val crossProfile = controller.navigate(redSara.startUrl.toASCIIString())

        assertEquals(junta.profileId, initial.activeProfileId)
        assertEquals(TrustMode.BROWSE_ONLY, crossProfile.resolution.trustMode)
        assertEquals(null, crossProfile.resolution.site)
        assertEquals(null, crossProfile.activeProfileId)
        assertEquals(2L, crossProfile.epoch)
        assertEquals(
            listOf(BrowserTransitionReason.NAVIGATE, BrowserTransitionReason.NAVIGATE),
            invalidations,
        )
    }

    @Test
    fun rawWebViewHistoryIsNeverSavedOrRestored() {
        val activitySource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val sessionPolicySource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/BrowserSessionStatePolicy.kt",
        )

        assertFalse("Activity must not save a WebView Bundle", "webView.saveState" in activitySource)
        assertFalse("Browser screen must not restore WebView history", "restoreState(" in screenSource)
        assertFalse("Browser screen must not capture WebView history", "saveState(" in screenSource)
        assertFalse(
            "The legacy raw-history holder must be deleted",
            projectFileExists(
                "app/src/main/java/dev/junta/firmamobile/browser/WebViewStateHolder.kt",
            ),
        )
        assertTrue(
            "Legacy saved history must be explicitly discarded",
            "discardLegacyWebViewState(savedInstanceState)" in activitySource &&
                "LEGACY_WEBVIEW_HISTORY_KEY" in sessionPolicySource,
        )
        assertTrue(
            "Every fresh WebView must load the revalidated catalog entry URL",
            "validatedEntryUrl" in screenSource &&
                "requestedUrl ?: validatedEntryUrl" in screenSource &&
                "webView.loadUrl(entryTarget)" in screenSource,
        )
    }

    @Test
    fun foreignIframeCannotChangeTheEffectiveTopLevelProfile() {
        val redSara = profile("reg-age-redsara")
        val controller = BrowserTrustController(
            BrowserUrlPolicy(qaRegistry, redSara.profileId),
            SensitiveFlowInvalidator {},
        )
        val current = controller.navigate(redSara.startUrl.toASCIIString())
        val epochBefore = current.epoch
        val adapter = MiniAppletBridgeAdapter(
            activeProfileId = { controller.current().activeProfileId },
        )

        val result = adapter.route(
            rawMessage = juntaMessage(),
            sourceOrigin = Uri.parse("https://www.juntadeandalucia.es"),
            isMainFrame = false,
            navigationEpoch = epochBefore,
        )

        assertTrue(result is MiniAppletBridgeRouteResult.Rejected)
        assertEquals(
            SigningErrorCode.NAVIGATION_CHANGED,
            (result as MiniAppletBridgeRouteResult.Rejected).code,
        )
        assertEquals(redSara.profileId, controller.current().activeProfileId)
        assertEquals(epochBefore, controller.current().epoch)
    }

    @Test
    fun staleBridgeBindingIsRejectedAfterNavigationEpochAdvances() {
        val origin = TrustedOrigin("https", "reg.redsara.es", 443)
        var epoch = 11L
        val posted = mutableListOf<String>()
        val registry = MiniAppletReplyRegistry(
            currentNavigationEpoch = { epoch },
            currentOrigin = { origin },
        )
        val requestId = UUID.fromString(REQUEST_ID)
        val channel = checkNotNull(
            registry.create(
                requestId = requestId,
                context = signingContext(origin, epoch),
                postMessage = posted::add,
            ),
        )

        epoch++

        assertFalse(channel.success(LocalSignature(byteArrayOf(1)), byteArrayOf(2)))
        assertTrue(posted.isEmpty())
        assertTrue(registry.abandonAll().isEmpty())
    }

    @Test
    fun unresolvedOriginCannotMatchMissingEffectiveProfile() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        assertTrue(
            "Resolved profile must be non-null before matching",
            "resolvedProfileId != null" in screenSource,
        )
        assertTrue(
            "Effective profile must be non-null before matching",
            "effectiveTopLevelProfileId != null" in screenSource,
        )
        assertTrue(
            "Only equal non-null profile identifiers may match",
            "resolvedProfileId == effectiveTopLevelProfileId" in screenSource,
        )
    }


    @Test
    fun currentSiteClearCannotFallBackToGlobalBrowserDataDeletion() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val chromeSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserChromeComponents.kt",
        )

        assertTrue(
            "Current-site clearing must call the exact-origin cleaner",
            "siteDataCleaner.clearOrigin" in screenSource,
        )
        assertTrue(
            "Global deletion must use a separate confirmed cleaner method within the forced cookie purge transaction",
            "siteDataCleaner.compatibility.clearAfterCompatibilityPurge" in screenSource &&
                "forceCookiePurge = true" in screenSource,
        )
        assertFalse(
            "BrowserScreen must not call CookieManager global deletion directly",
            "removeAllCookies" in screenSource || "CookieManager.getInstance" in screenSource,
        )
        assertFalse(
            "BrowserScreen must not call WebStorage global deletion directly",
            "deleteAllData" in screenSource || "WebStorage.getInstance" in screenSource,
        )
        assertTrue(
            "The overflow menu must expose distinct site, session and global actions",
            "onClearCurrentSiteRequested" in chromeSource &&
                "onClearSessionRequested" in chromeSource &&
                "onDeleteAllBrowserDataRequested" in chromeSource,
        )
        assertFalse(
            "Measured MULTI_PROFILE support must not silently opt the WebView into a physical profile",
            "WebViewCompat.setProfile" in screenSource,
        )
    }

    @Test
    fun confirmedBrowserDataClearInvalidatesNavigationEpochBeforeDeletion() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val currentSiteBlock = screenSource
            .substringAfter("        onClearCurrentSite = {", missingDelimiterValue = "")
            .substringBefore("        onClearSession = popupFrame?.resetSession")
        val globalClearBlock = screenSource
            .substringAfter("    fun deleteAllBrowserData() {", missingDelimiterValue = "")
            .substringBefore("    fun retireOwnedWebView(")

        assertTrue("Current-site clear handler must be present", currentSiteBlock.isNotEmpty())
        assertTrue("Global clear handler must be present", globalClearBlock.isNotEmpty())
        assertTrue(
            "Current-site clear must invalidate the navigation epoch before deleting site data",
            currentSiteBlock.indexOf("advanceNavigationEpoch()") in
                0 until currentSiteBlock.indexOf("siteDataCleaner.clearOrigin"),
        )
        assertTrue(
            "Global clear must invalidate the navigation epoch before starting global deletion",
            globalClearBlock.indexOf("advanceNavigationEpoch()") in
                0 until globalClearBlock.indexOf("siteDataCleaner.compatibility.clearAfterCompatibilityPurge"),
        )
    }

    @Test
    fun failedCurrentSiteClearAlsoBlocksAutomaticFactoryReloadUntilExplicitRetry() {
        val screen = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val clear = screen.substringAfter("onClearCurrentSite = {", missingDelimiterValue = "")
            .substringBefore("onClearSession = popupFrame?.resetSession")
        val reload = screen.substringAfter("fun reloadBrowser() {").substringBefore("Box(Modifier.fillMaxSize())")
        assertTrue("Failure is recorded before reload is considered",
            "suppressEntryAfterFailedSiteClear = it == SiteClearResult.FAILED" in clear)
        assertTrue("Publish the actual transaction outcome through the completion helper",
            "siteDataClearLease.consume(clearRequest)" in clear &&
                "completeCurrentSiteClear(" in clear &&
                "clear = { if (cleared) result else SiteClearResult.FAILED }" in clear)
        assertTrue("Do not recreate the portal during current-site cookie cleanup",
            Regex(
                """if \(!clearState\.globalClearInProgress && !clearState\.siteClearInProgress\)""" +
                    """\s*\{\s*webViewRecreationEpoch\+\+\s*\}""",
            ).containsMatchIn(screen))
        assertTrue("Recreating a WebView for TLS preference clearing cannot bypass the failure",
            "else if (tlsGrant == null && !suppressEntryAfterFailedSiteClear)" in screen)
        assertTrue("Explicit user retry releases the guard", "suppressEntryAfterFailedSiteClear = false" in reload)
    }

    @Test
    fun browserEpochAuthorityIsSharedWithNormalClientAndRetirement() {
        val screen = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val helper = screen.substringAfter("fun incrementNavigationEpoch(").substringBefore("fun advanceNavigationEpoch(")
        val advance = screen.substringAfter("fun advanceNavigationEpoch(").substringBefore("fun cancelPendingCertificateSelection")
        val retire = screen.substringAfter("fun retireOwnedWebView(").substringBefore("fun releaseWebView(")
        val normal = screen.substringAfter("val client = JuntaWebViewClient(").substringBefore("isActiveWebView =")
        assertTrue("Atomic epoch is mirrored in one helper",
            "dedicatedOwnerEpoch.advance { navigationEpoch.longValue = it }" in helper)
        assertTrue("Both transitions use the shared epoch monitor",
            listOf(advance, retire).all { "synchronized(dedicatedOwnerEpoch)" in it && "incrementNavigationEpoch(publish = false)" in it })
        assertTrue("Chromium callbacks use the authoritative supplier", "currentNavigationEpoch = dedicatedOwnerEpoch" in normal)
        assertFalse("No independent Compose epoch increment", "navigationEpoch.longValue++" in screen)
    }

    @Test
    fun explicitNavigationAndCertificateActionsRevokeHiddenClientAuthWithoutRevokingExpectedReturn() {
        val screen = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val invalidation = screen.substringAfter("fun clearHiddenClientAuth() {").substringBefore("fun advanceNavigationEpoch")
        val advance = screen.substringAfter("fun advanceNavigationEpoch(").substringBefore("fun cancelPendingCertificateSelection")
        val abandon = screen.substringAfter("fun abandonClientAuth() {").substringBefore("fun recoverClientAuthPreparationFailure")
        val back = screen.substringAfter("fun goBack() {").substringBefore("BackHandler(")
        val reload = screen.substringAfter("fun reloadBrowser() {").substringBefore("Box(Modifier.fillMaxSize())")
        val change = screen.substringAfter("onChangeCertificate = {").substringBefore("onLockCertificate = {")
        val stop = screen.substringAfter("if (event == Lifecycle.Event.ON_STOP)").substringBefore("Lifecycle.Event.ON_START")
        assertTrue("Hidden grant and preconfirmation revoke through the same client",
            "client.clearPendingClientAuth()" in invalidation)
        assertFalse("No parallel UI preconfirmation authority", "preconfirmedInPlaceClientAuthRef" in screen)
        assertTrue("Only explicit epoch invalidation clears local grants", "if (nextUrl == null) clearHiddenClientAuth()" in advance)
        assertTrue("Abandon clears hidden grants", "clearHiddenClientAuth()" in abandon)
        assertTrue("Back invalidates before WebView navigation", back.indexOf("advanceNavigationEpoch()") in 0 until back.indexOf("webView?.goBack()"))
        assertTrue("Reload invalidates before WebView navigation", reload.indexOf("advanceNavigationEpoch()") in 0 until reload.indexOf("view?.reload()"))
        assertTrue("Certificate change clears grants before opening picker", change.indexOf("clearHiddenClientAuth()") in 0 until change.indexOf("onChangeCertificate()"))
        assertTrue("Hidden state participates in background revocation", "hasPendingClientAuth()" in stop)
        assertTrue("Expected external return is not unconditionally revoked", "if (!expectedReturn) clearHiddenClientAuth()" in stop)
    }

    @Test
    fun clearSessionLocksFirstAndExitsOnlyAfterBrowserCleanup() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val sessionBlock = screenSource
            .substringAfter("    fun clearSession() {", missingDelimiterValue = "")
            .substringBefore("    fun deleteAllBrowserData() {")

        val completion = screenSource
            .substringAfter("    fun finishSessionClear(", missingDelimiterValue = "")
            .substringBefore("    fun clearSession()")
        assertTrue("Clear-session handler must be present", sessionBlock.isNotEmpty())
        assertTrue("Partial cleanup must stay visible when leaving the browser",
            completion.contains("R.string.browser_clear_session_limited"))
        assertTrue("Partial cleanup must not be coerced to a Boolean success",
            completion.contains("if (cleared) clearResult else SiteClearResult.FAILED"))
        val lockIndex = sessionBlock.indexOf("onClearSession()")
        val epochIndex = sessionBlock.indexOf("advanceNavigationEpoch()")
        val transactionIndex = sessionBlock.indexOf("SessionThirdPartyCookies.transaction")
        val afterSiteIndex = sessionBlock.indexOf("val afterSite: (SiteClearResult) -> Unit")
        val preferenceIndex = sessionBlock.indexOf("clientCertPreferenceCoordinator.requestClear")
        val publicIndex = sessionBlock.indexOf("siteDataCleaner.clearOrigin")
        val profileIndex = sessionBlock.indexOf("siteDataCleaner.compatibility.clearProfileSessionInTransaction")
        assertTrue("Public and profiled cleanup must lock and invalidate navigation before entering the transaction",
            lockIndex >= 0 && lockIndex < epochIndex && epochIndex < transactionIndex)
        assertTrue("Client certificate preferences must clear in the callback after site/profile cleanup",
            afterSiteIndex > transactionIndex && preferenceIndex > afterSiteIndex &&
                publicIndex > preferenceIndex && profileIndex > publicIndex &&
                "afterSite(runCatching" in sessionBlock && "callback = afterSite" in sessionBlock)
        assertTrue("Exit must require the transaction and both cleanup results, with one completion lease",
            "sessionDataClearLease.consume(clearRequest)" in sessionBlock &&
                "finishSessionClear(cleared, clearResult, preferenceResult, profile == null)" in sessionBlock &&
                "complete(result != SiteClearResult.FAILED &&" in sessionBlock &&
                "certResult == ClientCertPreferenceClearResult.CLEARED)" in sessionBlock &&
                "else if (cleared)" in completion && "onExitBrowser()" in completion &&
                "completeUnboundSessionClear(" in completion)
    }

    @Test
    fun globalBrowserDataClearRemovesResourceCacheWithoutWideningCurrentSiteClear() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val currentSiteBlock = screenSource
            .substringAfter("        onClearCurrentSite = {", missingDelimiterValue = "")
            .substringBefore("        onClearSession = popupFrame?.resetSession")
        val globalClearBlock = screenSource
            .substringAfter("    fun deleteAllBrowserData() {", missingDelimiterValue = "")
            .substringBefore("    fun retireOwnedWebView(")
        val stopLoadingIndex = globalClearBlock.indexOf("stopLoading()")
        val clearCacheIndex = globalClearBlock.indexOf("clearCache(true)")
        val globalDeletionIndex = globalClearBlock.indexOf("siteDataCleaner.compatibility.clearAfterCompatibilityPurge")

        assertTrue("Current-site clear handler must be present", currentSiteBlock.isNotEmpty())
        assertTrue("Global clear handler must be present", globalClearBlock.isNotEmpty())
        assertFalse(
            "Current-site clear must not widen into application-wide WebView resource-cache deletion",
            "clearCache(true)" in currentSiteBlock,
        )
        assertTrue(
            "Global clear must remove the resource cache after stopping the view and before cookie/storage deletion",
            stopLoadingIndex >= 0 && clearCacheIndex in (stopLoadingIndex + 1) until globalDeletionIndex,
        )
    }

    @Test
    fun globalBrowserDataClearFailsClosedWithoutActiveWebViewOwner() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val globalClearBlock = screenSource
            .substringAfter("    fun deleteAllBrowserData() {", missingDelimiterValue = "")
            .substringBefore("    fun retireOwnedWebView(")
        val resetIndex = globalClearBlock.indexOf("globalClearResult = null")
        val ownerLookupIndex = globalClearBlock.indexOf("val webView = webViewRef.get()")
        val missingOwnerBranchIndex = globalClearBlock.indexOf("if (webView == null) {")
        val invalidateIndex = globalClearBlock.indexOf("globalDataClearLease.invalidate()")
        val failureIndex = globalClearBlock.indexOf("globalClearResult = false")
        val nonNullBranchIndex = globalClearBlock.indexOf("} else {")
        val beginIndex = globalClearBlock.indexOf("globalDataClearLease.begin(webView)")
        val globalDeletionIndex = globalClearBlock.indexOf("siteDataCleaner.compatibility.clearAfterCompatibilityPurge")

        val leaseSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserDataClearCompletionLease.kt",
        )
        assertTrue(
            "Global clear completion ownership must be typed to a non-null owner",
            "val globalDataClearLease = BrowserDataClearCompletionLease<Any>()" in leaseSource &&
                "BrowserDataClearCompletionLease<WebView?>()" !in screenSource &&
                "BrowserDataClearCompletionLease<Any?>()" !in leaseSource,
        )
        assertTrue(
            "A new global clear must hide the previous outcome before checking the WebView owner",
            resetIndex in 0 until ownerLookupIndex,
        )
        assertTrue("Global clear handler must expose the fail-closed owner boundary", globalClearBlock.isNotEmpty())
        assertTrue(
            "A missing WebView must invalidate stale completion ownership and publish failure",
            ownerLookupIndex >= 0 &&
                missingOwnerBranchIndex in (ownerLookupIndex + 1) until invalidateIndex &&
                invalidateIndex in (missingOwnerBranchIndex + 1) until failureIndex,
        )
        assertTrue(
            "Global cookie/WebStorage deletion must live only in the admitted non-null-owner branch",
            nonNullBranchIndex in (failureIndex + 1) until beginIndex &&
                beginIndex in (nonNullBranchIndex + 1) until globalDeletionIndex,
        )
    }

    @Test
    fun globalDataClearCompletionIsBoundToTheInitiatingWebView() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        val leaseSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserDataClearCompletionLease.kt",
        )

        assertTrue(
            "Global clear must use a one-shot non-null completion lease",
            "val globalDataClearLease = BrowserDataClearCompletionLease<Any>()" in leaseSource &&
                "globalDataClearLease.begin(webView)" in screenSource &&
                "globalDataClearLease.consume(clearRequest)" in screenSource,
        )
        assertTrue(
            "Profile disposal must invalidate a pending global-clear completion",
            "globalDataClearLease.invalidate()" in screenSource,
        )
        assertTrue(
            "A global purge retires the initiating WebView; only its completion may recreate a fresh view",
            "webViewRef.get() == null || webViewRef.get() === clearRequest.owner" in screenSource &&
                "webViewRecreationEpoch++" in screenSource &&
                "clearRequest.owner.loadUrl(validatedEntryUrl)" !in screenSource,
        )
        assertTrue("A failed global clear cannot automatically reload through the replacement factory",
            "suppressEntryAfterFailedSiteClear = !cleared" in screenSource)
    }

    @Test
    fun bridgeCompatibilityErrorIsBoundToTheInitiatingWebView() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val attachmentFailureMarker = "if (attachments.any { !it.listenerAttached || !it.documentStartScriptAttached })"
        val attachmentFailureBlock = screenSource
            .substringAfter(attachmentFailureMarker, missingDelimiterValue = "")
            .substringBefore("} else {")

        assertTrue(
            "BrowserScreen must retain the bridge attachment failure boundary",
            attachmentFailureBlock.isNotEmpty(),
        )
        assertTrue(
            "Only the exact initiating WebView may publish a deferred compatibility error",
            "webView.post {" in attachmentFailureBlock &&
                "isTopOwner(webView)" in attachmentFailureBlock &&
                "webViewRef.get() === owner" in screenSource &&
                "compatibilityError = true" in attachmentFailureBlock,
        )
    }

    @Test
    fun retiringPopupOwnerRevokesInteractiveDownloadLease() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val retirement = screenSource
            .substringAfter("    fun retireOwnedWebView(", missingDelimiterValue = "")
            .substringBefore("    fun releaseWebView(")
        assertTrue("Retirement must be bound to the exact WebView",
            "webViewRef.compareAndSet(webView, null)" in retirement)
        assertTrue("Retirement must revoke the detached normal client grant",
            "val retiredNormalClient = normalClientRef.getAndSet(null)" in retirement &&
                "retiredNormalClient.clearPendingClientAuth()" in retirement)
        assertTrue("Retirement must revoke the interactive mTLS download lease",
            "{ interactiveClientAuth.revokeDownloadLease() }" in retirement)
    }

    @Test
    fun webMessageBridgeReleaseIsBoundToTheExactWebViewOwner() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val onReleaseBlock = screenSource
            .substringAfter("    fun releaseWebView(", missingDelimiterValue = "")
            .substringBefore("    fun goBack()")

        assertTrue(
            "BrowserScreen must own bridge attachments through an exact-owner lease",
            "BrowserOwnedResourceLease<WebView, WebMessageBridgeAttachment>" in screenSource &&
                "bridgeAttachmentLease.bind(" in screenSource &&
                "WebMessageBridgeAttachment.combine(webView, attachments)" in screenSource,
        )
        assertTrue(
            "AndroidView release must release the exact bridge owner before destroying it",
            "onRelease = { releaseWebView(it) }" in screenSource &&
                onReleaseBlock.isNotEmpty() &&
                "bridgeAttachmentLease.release(webView)" in onReleaseBlock &&
                onReleaseBlock.indexOf("bridgeAttachmentLease.release(webView)") <
                onReleaseBlock.indexOf("webView.destroy()"),
        )
        assertFalse(
            "Bridge lifecycle must not use an unowned attachment reference",
            "AtomicReference<WebMessageBridgeAttachment?>" in screenSource ||
                "bridgeRef.set(attachment)" in screenSource,
        )
    }

    private fun profile(id: String) = BuiltInSiteProfiles.catalog.profiles.single {
        it.profileId == ProfileId(id)
    }

    private fun juntaMessage(): String = JSONObject()
        .put("type", "MINIAPPLET_SIGN")
        .put("documentId", DOCUMENT_ID)
        .put("requestId", REQUEST_ID)
        .put("dataB64", Base64.getEncoder().encodeToString("payload".encodeToByteArray()))
        .put("algorithm", "SHA1withRSA")
        .put("format", "CAdES")
        .put("extraProperties", "mode=explicit")
        .toString()

    private fun signingContext(origin: TrustedOrigin, epoch: Long) = SigningContext(
        profileId = "reg-age-redsara",
        profileVersion = 1,
        origin = origin,
        navigationId = NavigationId(DOCUMENT_ID),
        navigationEpoch = epoch,
        observedAt = Instant.parse("2030-01-01T00:00:00Z"),
    )

    private fun projectFileExists(relativePath: String): Boolean {
        val userDirectory = requireNotNull(System.getProperty("user.dir")) {
            "user.dir system property is unavailable"
        }
        var directory = File(userDirectory).canonicalFile
        repeat(8) {
            if (File(directory, relativePath).isFile) return true
            directory = directory.parentFile ?: return@repeat
        }
        return false
    }

    private companion object {
        const val DOCUMENT_ID = "123e4567-e89b-42d3-a456-426614174111"
        const val REQUEST_ID = "123e4567-e89b-42d3-a456-426614174000"
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserSecurityRegressionTest {
    @Test
    fun signingTtlAndReplayPathsUseMonotonicBoundedStateOnly() {
        val pendingSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/signing/PendingSignRequestStore.kt",
        )
        val coordinatorSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/signing/SigningCoordinator.kt",
        )
        val bridgeSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/WebMessageBridge.kt",
        )
        val shimSource = listOf("bootstrap", "handlers", "installation").joinToString("") {
            projectSource("app/src/main/res/raw/afirma_shim_$it.js")
        }

        assertTrue(
            "Pending request and reply replay state must use a TTL-bounded ledger",
            "BoundedReplayLedger" in pendingSource && "BoundedReplayLedger" in bridgeSource,
        )
        assertTrue(
            "Request and active-operation boundaries must use process monotonic time",
            "MonotonicSecurityTime.isExpiredOrInvalid" in pendingSource &&
                "MonotonicSecurityTime.isExpiredOrInvalid" in coordinatorSource &&
                "MonotonicSecurityTime.remaining" in coordinatorSource,
        )
        assertFalse(
            "Civil clocks must not decide request or reply expiry",
            "Duration.between(request.context.observedAt" in coordinatorSource ||
                "clock.millis() >= binding" in bridgeSource ||
                "isExpired(expiresAt: Instant)" in pendingSource,
        )
        assertFalse(
            "Bridge security identifiers must never fall back to Math.random",
            "Math.random" in shimSource,
        )
        assertTrue(
            "AFIRMA URI forwarding must fail closed without a Web Crypto UUID",
            "const uriRequestId = secureRequestId()" in shimSource &&
                "if (!uriRequestId)" in shimSource,
        )
    }

    @Test
    fun legacyUriBridgeCannotBypassTheNativePreparationInterlock() {
        val source = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val handler = source.substringAfter(
            "fun admitParsedNative(", missingDelimiterValue = "",
        ).substringBefore("fun advanceNavigationEpoch(")
        assertTrue(
            "Legacy URI notifications must use the current native admission state",
            "operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.NATIVE_REQUEST)" in handler,
        )
        val stateCollector = source.substringAfter("fun operationState(", missingDelimiterValue = "")
            .substringBefore("var nativeRetrievalPrompt")
        val pendingOperations = listOf(
            BrowserOperation.NATIVE_AFIRMA to "nativeAfirma.hasPending || nativeSave.hasPending",
            BrowserOperation.NATIVE_FALLBACK to "nativeFallback.hasPending",
            BrowserOperation.RETRIEVAL to "retrievalPending",
        )
        for ((operation, flag) in pendingOperations) {
            assertTrue(
                "The admission state must sample $flag",
                "BrowserOperation.${operation.name}.takeIf { $flag }" in stateCollector,
            )
            assertTrue(
                "A pending $operation must block legacy URI admission",
                BrowserOperationState(setOf(operation)).blocks(BrowserAdmission.NATIVE_REQUEST),
            )
        }
        assertTrue("Reservation must precede every native handoff",
            handler.indexOf("nativeAdmission.reserve(") in 0 until handler.indexOf("prepareNativeAfirma(token"))
        assertTrue("Modern GET must use unified admission", "offerNativeAfirma(owner, rawUri, page)" in source)
        assertTrue("Verified parent must use unified admission", "offerNativeAfirma(owner, raw, page)" in source)
        assertTrue("Reviewed URI must use unified admission",
            "offerReviewedNative(request.uri, request.sourceOrigin.serialized)" in source)
        assertTrue("Reviewed URI must converge on the same handler",
            "offerNativeAfirma(owner, rawUri, page)" in source.substringAfter("fun offerReviewedNative("))
        assertTrue("Preparation is canceled on background, not silently restarted",
            "nativeRetrieval.onBackground()" in source)
    }

    @Test
    fun clientTlsWebViewWaitsForGenerationBoundPreferenceBarrier() {
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val barrierSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceBarrier.kt",
        )
        val coordinatorSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceCoordinator.kt",
        )

        assertTrue(
            "Client TLS entry must request a process-scoped asynchronous clear",
            "clientCertPreferenceCoordinator.requestClear" in screenSource &&
                "ClientCertPreferenceClearResult.CLEARED" in screenSource,
        )
        assertTrue(
            "The dedicated grant may be activated only inside the successful callback",
            "clientAuthGrant = grant" in screenSource &&
                "clientAuthClearRequest.compareAndSet" in screenSource,
        )
        assertFalse(
            "BrowserScreen must never call the platform static preference API directly",
            "WebView.clearClientCertPreferences" in screenSource,
        )
        assertFalse(
            "A confirmed target must not directly activate a Client TLS grant",
            "clientAuthGrant = ClientAuthGrant" in screenSource,
        )
        assertTrue(
            "Timeout must be exactly three seconds and callbacks generation-bound",
            "Duration.ofSeconds(3)" in barrierSource &&
                "token.generation" in barrierSource &&
                "finishSuccess(token)" in coordinatorSource,
        )
        assertTrue(
            "Renderer, disposal, profile and background paths must use process cleanup",
            "DisposableEffect(selectedServiceId, clientCertPreferenceCoordinator)" in screenSource &&
                ("DisposableEffect(selectedServiceId, lifecycleOwner, clientCertPreferenceCoordinator, " +
                    "nativeRetrieval, nativeAfirma)") in screenSource &&
                "Lifecycle.Event.ON_STOP" in screenSource &&
                "abandonClientAuth" in screenSource,
        )
        assertTrue(
            "Post-callback validation failures must share one fail-closed recovery path",
            "recoverClientAuthPreparationFailure(requestAnotherClear" in screenSource,
        )
        assertTrue(
            "Profile changes must recreate local authorizer and callback ownership",
            "remember(selectedServiceId)" in screenSource &&
                "AtomicReference<ClientCertPreferenceClearRequest?>" in screenSource,
        )
    }

    @Test
    fun nativeSaveUsesTheSameOwnerScopedReturnBoundaryAsOtherSafPickers() {
        val activity = projectSource("app/src/main/java/dev/junta/firmamobile/MainActivity.kt")
        val picker = activity.substringAfter("private val nativeSavePicker =")
            .substringBefore("override fun onCreate")
        assertTrue("nativeSaveReturnToken?.let(browserExternalReturn::finish)" in picker)
        assertTrue(picker.indexOf("browserExternalReturn::finish") < picker.indexOf("nativeSaveLedger.deliver(uri)"))
        assertTrue("withBrowserExternalReturn(onToken = { nativeSaveReturnToken = it })" in picker)
        val screen = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val observer = screen.substringAfter("var wasBackgrounded = false")
            .substringBefore("lifecycleOwner.lifecycle.addObserver(observer)")
        assertTrue("nativeSave.onBackground(expectedReturn)" in observer)
        assertTrue("if (!returnStillValid) nativeSave.invalidate()" in observer)
        assertTrue("clientAuthGrant != null" in observer)
        assertTrue("popupStack.externalReturn.onStop(currentMayRetainExternalReturn)" in observer)
        assertTrue("popupStack.externalReturn.onStart(currentConsumeExternalReturn)" in observer)
        assertTrue("val preservingClear = preserveInteractiveWebViewDuringClear || popupClearLease.preserving" in observer)
        assertTrue("val revokeLegacy = hadClientAuthState && !expectedReturn" in observer)
        assertTrue("if (revokeLegacy && !preservingClear && popupStack.isTop(popupFrame?.token))" in observer)
        val save = screen.substringAfter("val nativeSave = remember(").substringBefore("val nativeAdmission =")
        assertTrue("popupStack.isTop(popupFrame?.token) && activePopup == null" in save)
        assertTrue("nativeDocumentCurrent(token.owner, token.epoch, page)" in screen)
        assertTrue("retainedLegacyState && (!returnStillValid || !sameIdentity || !grantLive)" in observer)
    }

    @Test
    fun clientCertPreferenceFailureIsProcessScopedAndBlocksWebViewCreation() {
        val appSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/JuntaFirmaApplication.kt",
        )
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        assertTrue(
            "The preference coordinator must be owned by the Application process",
            "clientCertPreferenceCoordinator" in appSource &&
                "ClientCertPreferenceCoordinator" in appSource,
        )
        assertTrue(
            "CLEARING or FAILED must suppress all AndroidView creation",
            "clientCertPreferenceState" in screenSource &&
                "ClientCertPreferenceBarrierState.IDLE" in screenSource &&
                "clientCertPreferenceBlocked || clearState.sessionExitInProgress" in screenSource &&
                "if (!browserViewBlocked) key(" in screenSource,
        )
        assertTrue(
            "A failed process-wide clear must have a distinct recovery request",
            "beginClientCertPreferenceRecovery" in screenSource &&
                "ClientCertPreferenceClearResult.CLEARED" in screenSource,
        )
    }

    @Test
    fun rendererDeathInvalidatesBothNormalAndClientTlsSessions() {
        val clientSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/JuntaWebViewClient.kt",
        )
        val clientAuthSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/ClientAuthWebViewClient.kt",
        )
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        assertTrue(
            "Normal WebView renderer death must identify the exact affected WebView",
            "callbacks.onRenderProcessGone(view)" in clientSource,
        )
        assertTrue(
            "Client TLS renderer death must abandon its one-shot grant",
            "requestHandler.abandon()" in clientAuthSource &&
                "callbacks.onRenderProcessGone(view)" in clientAuthSource,
        )
        assertTrue(
            "Only the active WebView may trigger renderer recovery",
            "if (webViewRef.get() !== view) return" in screenSource &&
                "if (!webViewRef.compareAndSet(webView, null)) return" in screenSource,
        )
        assertTrue(
            "Renderer death must close bridge state and advance the navigation epoch",
            "bridgeAttachmentLease.close()" in screenSource &&
                "advanceNavigationEpoch()" in screenSource,
        )
        assertTrue(
            "Renderer death must force a fresh WebView",
            "webViewRecreationEpoch++" in screenSource &&
                "if (!browserViewBlocked) key(" in screenSource &&
                "webViewRecreationEpoch" in screenSource,
        )
        assertFalse(
            "A fresh WebView must never restore the dead renderer's history",
            "restoreOrLoad" in screenSource || "restoreState(" in screenSource,
        )
    }

    @Test
    fun dedicatedDownloadCredentialReadsCheckLiveClientAndPhysicalOwner() {
        val screen = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val closure = screen.substringAfter("ClientTlsIdentity(host) {")
            .substringBefore("} else null")
        assertTrue("client.identityForDownload(webView).takeIf {" in closure)
        assertTrue("isTopOwner(webView) && dedicatedClientRef.get() === client" in closure)
        assertFalse("handler.identityForDownload()" in closure)
    }

    @Test
    fun terminalTlsReturnDispatchChecksLiveOwnerBeforeUiHandoff() {
        val client = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/ClientAuthWebViewClient.kt",
        )
        val screen = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val dispatch = client.substringAfter("private fun postTerminalReturn(")
            .substringBefore("private fun startOwnedNavigation(")
        assertTrue("Handler(Looper.getMainLooper()).post {" in dispatch)
        assertTrue("if (currentOwnedBinding(view) == binding) onTerminalReturnUrl(url)" in dispatch)
        val handoff = screen.substringAfter("onTerminalReturnUrl = terminalReturn@{")
            .substringBefore("dedicatedClientRef.set(client)")
        assertTrue("clientAuthGrant != tlsGrant" in handoff)
        assertTrue("tlsGrant.navigationEpoch != navigationEpoch.longValue" in handoff)
        assertTrue("!isTopOwner(webView)" in handoff)
        assertTrue("pendingNormalUrl.set(rawUrl)" in handoff)
        assertFalse("mainHandler.post" in handoff)
    }

    @Test
    fun trustedWebViewExplicitlyDisablesGeolocation() {
        val webViewSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/TrustedJuntaWebView.kt",
        )
        val supportSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/TrustedWebViewSupport.kt",
        )

        assertTrue(
            "TrustedJuntaWebView must apply shared trusted browser settings",
            "settings.configureTrustedBrowserSettings()" in webViewSource,
        )
        assertTrue(
            "WebView geolocation must be explicitly disabled in production settings",
            "setGeolocationEnabled(false)" in supportSource,
        )
    }

    @Test
    fun manualUrlEditorSurfaceIsAbsentFromProductionBrowserChrome() {
        val addressSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserAddressBar.kt",
        )
        val chromeSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserChromeComponents.kt",
        )
        val screenSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )

        assertTrue(
            "Sanitized host presentation must remain available",
            "object BrowserAddressPresentation" in addressSource,
        )
        assertFalse(
            "Production main source must not retain the dormant manual URL editor",
            "internal fun BrowserAddressBar(" in addressSource ||
                "BasicTextField" in addressSource ||
                "onEditingChange" in addressSource ||
                "onSubmit" in addressSource,
        )
        assertFalse(
            "Browser chrome must not retain dormant hooks that can expose arbitrary address UI",
            "onIdentityClick" in chromeSource || "editingContent" in chromeSource,
        )
        assertFalse(
            "BrowserLayout must not configure a dormant manual-editor slot",
            "editingContent = null" in screenSource,
        )
    }

    @Test
    fun tunnelRouteDiagnosticsRequireActiveSigningRequestOwnership() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )
        val callbackBlock = source
            .substringAfter(
                "private fun onTunnelRouteEvent(requestId: UUID, event: TunnelRouteEvent) {",
                missingDelimiterValue = "",
            )
            .substringBefore("\n    private fun activeWebViewMatches")

        val orchestratorSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/SigningOrchestrator.kt",
        )
        assertTrue(
            "Tunnel route diagnostics must be emitted only after active request ownership is accepted",
            callbackBlock.isNotEmpty() &&
                "if (signing?.onTunnelRouteEvent(requestId, event) == true) {" in callbackBlock &&
                "signingCoordinator.onTunnelRouteEvent(requestId, event)" in orchestratorSource &&
                "sanitizedLogger.recordTunnelRouteEvent(event)" in callbackBlock,
        )
    }

    @Test
    fun javascriptDialogsLeaveTheDecisionToTheUserInsteadOfAutoAnswering() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/JuntaWebChromeClient.kt",
        )
        for (name in listOf("onJsAlert", "onJsBeforeUnload", "onJsConfirm", "onJsPrompt")) {
            val block = source.substringAfter("override fun $name(", missingDelimiterValue = "")
                .substringBefore("\n    override fun ")
            assertTrue("$name must delegate the visible decision to WebView", block.contains("): Boolean = false"))
            assertFalse("$name must not accept for the user", block.contains("result.confirm()"))
            assertFalse("$name must not cancel for the user", block.contains("result.cancel()"))
        }
        // Dialog behavior does not grant camera, microphone, or location access.
        assertTrue(source.contains("request.deny()"))
        assertTrue(source.contains("callback.invoke(origin, false, false)"))
    }

    @Test
    fun everyStaAdapterUsesItsOwnHostPolicyInsteadOfJuntaDefaultTransport() {
        val source = projectSource("app/src/main/java/dev/junta/firmamobile/signing/RuntimeSigningAdapters.kt")
        for (name in listOf("Melilla", "Extremadura", "LaPalma", "Huesca", "Burgos")) {
            assertTrue("Missing exact host policy for $name", source.contains(
                "${name}BatchProtocolAdapter(transport = dev.junta.firmamobile.network.StaBatchHttpTransport(" +
                    "dev.junta.firmamobile.network.${name}BatchUrlPolicy()::validate))"))
            assertFalse(source.contains("${name}BatchProtocolAdapter(transport = HttpsProfileHttpTransport())"))
        }
    }

    @Test
    fun logoutLocksBeforeFallibleCleanupAndAutomaticPreparationStaysScoped() {
        val source = projectSource("app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt")
        val logout = source.substringAfter("    fun clearSession() {")
            .substringBefore("    fun deleteAllBrowserData() {")
        assertTrue("Popup reset delegates to the session root",
            "onClearSession = popupFrame?.resetSession ?: ::clearSession" in source)
        assertTrue("All nested popups are retired before clearing session data",
            "popupStack.clear()" in logout)
        assertTrue(logout.indexOf("onClearSession()") >= 0)
        assertTrue(logout.indexOf("onClearSession()") < logout.indexOf("abandonClientAuth()"))
        assertTrue(logout.contains("clearProfileSessionInTransaction("))
        assertTrue(logout.contains("finishSessionClear("))
        val completion = source.substringAfter("fun finishSessionClear(").substringBefore("fun clearSession()")
        assertTrue(completion.contains("onExitBrowser()"))
        val automatic = source.substringAfter("fun beginClientCertPreferenceRecovery()")
            .substringBefore("fun offerReviewedNative(")
        assertTrue(automatic.contains("clearProfileSession(profile, webViewCapabilities)"))
        assertFalse(automatic.contains("clearAllSessionCookies = true"))
        assertFalse(automatic.contains("clearProfileSessionInTransaction("))
    }

}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserBatchSecurityRegressionTest {
    @Test
    fun browserScreenForwardsMelillaBatchRuntimeCallbacksIntoTheBridge() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt",
        )
        val bridgeBlock = source
            .substringAfter("runCatching { WebMessageBridge(", missingDelimiterValue = "")
            .substringBefore("}.attach(")

        assertTrue(
            "BrowserScreen must expose an explicit Melilla batch request callback",
            "onMelillaBatchRequest:" in source,
        )
        assertTrue(
            "BrowserScreen must expose an explicit Melilla batch cancellation callback",
            "onMelillaBatchCancel:" in source,
        )
        assertTrue(
            "The WebMessageBridge instance must forward the exact Melilla batch request callback",
            bridgeBlock.isNotEmpty() &&
                "onMelillaBatchRequest = {" in bridgeBlock &&
                "request: MelillaBatchBridgeRequest" in bridgeBlock &&
                "reply: MelillaBatchReplyChannel" in bridgeBlock &&
                "onMelillaBatchRequest(request, reply)" in bridgeBlock,
        )
        assertTrue(
            "The WebMessageBridge instance must forward the exact Melilla batch cancellation callback",
            bridgeBlock.isNotEmpty() &&
                "onMelillaBatchCancel = onMelillaBatchCancel" in bridgeBlock,
        )
    }

    @Test
    fun mainActivityComposesMelillaBatchThroughOneOwnedSigningFlow() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )
        val adaptersSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/signing/RuntimeSigningAdapters.kt",
        )
        val orchestratorSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/SigningOrchestrator.kt",
        )
        val browserBlock = source
            .substringAfter("BrowserScreen(", missingDelimiterValue = "")
            .substringBefore("\n                        )")
        assertTrue(
            "The Activity-owned signing orchestrator must own a dedicated Melilla batch coordinator",
            "private val batchSigningCoordinator: BatchSigningCoordinator" in orchestratorSource &&
                "batchSigningCoordinator = batchSigningCoordinator" in source &&
                "scope = lifecycleScope" in source,
        )
        assertTrue(
            "Melilla batch protocol must use the existing direct HTTPS transport stack",
            ("MelillaBatchProtocolAdapter(transport = dev.junta.firmamobile.network.StaBatchHttpTransport(" +
                "dev.junta.firmamobile.network.MelillaBatchUrlPolicy()::validate))") in adaptersSource,
        )
        val routesSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/BatchBridgeSigningRoutes.kt",
        )
        assertTrue(
            "MainActivity must normalize only against the built-in Melilla profile registry",
            "batchBridgeRoutes = signingModule.batchBridgeRoutes(BuiltInSiteProfiles.runtimeRegistry)" in source &&
                "MelillaBatchSigningAdapter(registry)" in routesSource,
        )
        assertTrue(
            "BrowserScreen must forward Melilla request and cancellation into MainActivity",
            browserBlock.isNotEmpty() &&
                "onMelillaBatchRequest = ::prepareMelillaBatchSigning" in browserBlock &&
                "onMelillaBatchCancel = { requestId ->" in browserBlock,
        )
    }

    @Test
    fun melillaAndOrdinarySigningUseSharedOwnershipAndCancellation() {
        val source = projectSource("app/src/main/java/dev/junta/firmamobile/MainActivity.kt")
        val orchestratorSource = projectSource("app/src/main/java/dev/junta/firmamobile/SigningOrchestrator.kt")
        val browserBlock = source.substringAfter("BrowserScreen(", missingDelimiterValue = "")
            .substringBefore("\n                        )")
        val ordinaryPrepareBlock = orchestratorSource
            .substringAfter("    fun prepareMiniAppletSigning(", missingDelimiterValue = "")
            .substringBefore("\n    fun confirmSigning")
        val batchPrepareBlock = orchestratorSource
            .substringAfter("    fun prepareMelillaBatchSigning(", missingDelimiterValue = "")
            .substringBefore("\n    fun confirmSigning")
        assertTrue(
            "Ordinary signing must claim shared ownership before coordinator prepare",
            ordinaryPrepareBlock.isNotEmpty() &&
                "signingFlowOwnership.acquire(SigningFlowKind.ORDINARY, requestId)" in ordinaryPrepareBlock,
        )
        assertTrue(
            "Batch signing must claim the same shared ownership before coordinator prepare",
            batchPrepareBlock.isNotEmpty() &&
                "signingFlowOwnership.acquire(SigningFlowKind.BATCH, requestId)" in batchPrepareBlock,
        )
        assertTrue(
            "Confirm, cancel, and terminal dismissal must route through the current owner",
            "signingFlowOwnership.current()" in orchestratorSource &&
                "when (owner.kind)" in orchestratorSource &&
                "onDismissSigningState = ::dismissSigningState" in browserBlock,
        )
        val cancelBlock = orchestratorSource
            .substringAfter("    fun cancelSigning(", missingDelimiterValue = "")
            .substringBefore("\n    fun dismissSigningState")
        assertTrue(
            "Active signing cancellation must retain ownership until the signing job actually completes",
            cancelBlock.isNotEmpty() &&
                "cancellationJob.invokeOnCompletion" in cancelBlock &&
                "signingFlowOwnership.release(owner.kind, owner.requestId)" in cancelBlock &&
                cancelBlock.indexOf("cancellationJob.invokeOnCompletion") <
                cancelBlock.indexOf("cancellationJob.cancel()"),
        )
    }

    @Test
    fun ordinarySigningPreparationEmitsOnlyQaSanitizedBoundaryDiagnostics() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )
        val orchestratorSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/SigningOrchestrator.kt",
        )
        val preparationBlock = orchestratorSource
            .substringAfter("    fun prepareMiniAppletSigning(", missingDelimiterValue = "")
            .substringBefore("\n    fun prepareMelillaBatchSigning")
        val preparationDiagnosticBlock = preparationBlock
        val diagnosticBlock = source
            .substringAfter("private fun recordMiniAppletBridgeDiagnostic(", missingDelimiterValue = "")
            .substringBefore("\n    private fun prepareMelillaBatchSigning")

        assertTrue("ordinary signing must distinguish ownership rejection", "OWNERSHIP_REJECTED" in preparationBlock)
        assertTrue(
            "ordinary signing must record accepted preparation",
            "PREPARE_READY" in preparationDiagnosticBlock,
        )
        assertTrue(
            "ordinary signing must record rejected preparation",
            "PREPARE_REJECTED" in preparationDiagnosticBlock,
        )
        assertTrue("preparation diagnostics must be QA-only", "BuildConfig.ALLOW_QA_PROFILES" in diagnosticBlock)
        assertTrue(
            "preparation diagnostics must use sanitized bridge logging",
            "recordMiniAppletBridge(" in diagnosticBlock,
        )
        assertTrue(
            "preparation diagnostics must log only normalized algorithm",
            "algorithm = request.normalized.algorithm.name" in diagnosticBlock,
        )
        assertTrue(
            "preparation diagnostics must log only normalized format",
            "format = request.normalized.format.name" in diagnosticBlock,
        )
        assertTrue("preparation diagnostics must not log request ids", "requestId =" !in diagnosticBlock)
    }

    @Test
    fun mainActivityComposesExtremaduraBatchThroughTheSameOwnedSigningFlow() {
        val source = projectSource(
            "app/src/main/java/dev/junta/firmamobile/MainActivity.kt",
        )
        val adaptersSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/signing/RuntimeSigningAdapters.kt",
        )
        val moduleBlock = source
            .substringAfter("val signingModule = app.appContainer.createSigningModule(", missingDelimiterValue = "")
            .substringBefore("\n        )")
        val coordinatorBlock = source
            .substringAfter("batchSigningCoordinator = signingModule.batch(", missingDelimiterValue = "")
            .substringBefore("\n        )")
        val routesSource = projectSource(
            "app/src/main/java/dev/junta/firmamobile/browser/BatchBridgeSigningRoutes.kt",
        )
        assertTrue(
            "The batch routes must own a distinct Extremadura normalizer and reply sink",
            "ExtremaduraBatchBridgeAdapter.PROFILE_ID to\n" +
                "            ExtremaduraBatchSigningAdapter(registry).let { " +
                "Route(it::normalize, it::replySink) }" in routesSource,
        )
        assertTrue(
            "Runtime adapters must create fixed Melilla and Extremadura STA protocol adapters over HTTPS transport",
            ("MelillaBatchProtocolAdapter(transport = dev.junta.firmamobile.network.StaBatchHttpTransport(" +
                "dev.junta.firmamobile.network.MelillaBatchUrlPolicy()::validate))") in adaptersSource &&
                ("ExtremaduraBatchProtocolAdapter(transport = dev.junta.firmamobile.network.StaBatchHttpTransport(" +
                    "dev.junta.firmamobile.network.ExtremaduraBatchUrlPolicy()::validate))") in adaptersSource,
        )
        assertTrue(
            "MainActivity must assemble batch signing through its owned module and active profile registry",
            moduleBlock.isNotEmpty() &&
                coordinatorBlock.isNotEmpty() &&
                "certificateSession = app.certificateSession" in moduleBlock &&
                "scope = lifecycleScope" in moduleBlock,
        )
        assertTrue(
            "Batch coordinator must use the current origin and navigation epoch",
            "currentOrigin = { currentSigningOrigin() }" in coordinatorBlock &&
                "currentNavigationEpoch = { currentNavigationEpoch }" in coordinatorBlock &&
                "profileDisplayName = melillaProfile.displayName" in coordinatorBlock &&
                "compatibilityStatus = melillaProfile.compatibilityStatus" in coordinatorBlock &&
                "profileRegistry = BuiltInSiteProfiles.runtimeRegistry" in coordinatorBlock,
        )
    }

    @Test
    fun extremaduraCoordinatorBindsAdaptersAndMetadata() {
        val moduleSource = projectSource("app/src/main/java/dev/junta/firmamobile/signing/SigningModule.kt")
        val moduleBatchBlock = moduleSource.substringAfter("    fun batch(", missingDelimiterValue = "")
            .substringBefore("\n    }")
        val moduleCoordinatorBlock = moduleBatchBlock
            .substringAfter("return BatchSigningCoordinator(", missingDelimiterValue = "")
            .substringBefore("\n        )")
        assertTrue(
            "The batch coordinator must resolve its adapters and bind confirmation metadata to the active profile",
            moduleCoordinatorBlock.isNotEmpty() &&
                "val adapters = RuntimeSigningAdapters.batch(onLugoStage = onLugoStage)" in moduleBatchBlock &&
                "certificateSession = certificateSession" in moduleCoordinatorBlock &&
                "adapter = checkNotNull(adapters.resolve(MelillaBatchProtocolAdapter.ID))" in moduleCoordinatorBlock &&
                "adapterResolver = adapters::resolve" in moduleCoordinatorBlock,
        )
        assertTrue(
            "Batch coordinator must bind current profile and navigation metadata",
            "currentOrigin = currentOrigin" in moduleCoordinatorBlock &&
                "currentNavigationEpoch = currentNavigationEpoch" in moduleCoordinatorBlock &&
                "profileDisplayName = profileDisplayName" in moduleCoordinatorBlock &&
                "compatibilityStatus = compatibilityStatus" in moduleCoordinatorBlock &&
                "profileRegistry = profileRegistry" in moduleCoordinatorBlock,
        )
    }

    @Test
    fun extremaduraRoutesAndOwnershipUseExactProfile() {
        val source = projectSource("app/src/main/java/dev/junta/firmamobile/MainActivity.kt")
        val routesSource = projectSource("app/src/main/java/dev/junta/firmamobile/browser/BatchBridgeSigningRoutes.kt")
        val orchestratorSource = projectSource("app/src/main/java/dev/junta/firmamobile/SigningOrchestrator.kt")
        val batchPrepareBlock = orchestratorSource
            .substringAfter("    fun prepareMelillaBatchSigning(", missingDelimiterValue = "")
            .substringBefore("\n    fun confirmSigning")
        assertTrue(
            "Melilla and Extremadura normalizers must use the same active profile registry",
            "batchBridgeRoutes = signingModule.batchBridgeRoutes(BuiltInSiteProfiles.runtimeRegistry)" in source &&
                "MelillaBatchSigningAdapter(registry)" in routesSource &&
                "ExtremaduraBatchSigningAdapter(registry)" in routesSource,
        )
        assertTrue(
            "MainActivity must normalize an accepted batch with the adapter fixed to its exact profile id",
            batchPrepareBlock.isNotEmpty() &&
                "batchBridgeRoutes.dispatch(request, reply)" in batchPrepareBlock &&
                "routes[request.profileId.value]" in routesSource &&
                "MelillaBatchBridgeAdapter.PROFILE_ID to" in routesSource &&
                "ExtremaduraBatchBridgeAdapter.PROFILE_ID to" in routesSource,
        )
        assertTrue(
            "Extremadura batch requests must retain the existing single BATCH ownership gate",
            batchPrepareBlock.isNotEmpty() &&
                "val requestId = normalized.requestId" in batchPrepareBlock &&
                "signingFlowOwnership.acquire(SigningFlowKind.BATCH, requestId)" in batchPrepareBlock &&
                "batchSigningCoordinator.prepare(normalized, replySink)" in batchPrepareBlock &&
                batchPrepareBlock.indexOf("signingFlowOwnership.acquire(SigningFlowKind.BATCH, requestId)") <
                    batchPrepareBlock.indexOf("batchSigningCoordinator.prepare(normalized, replySink)"),
        )
    }

}

private fun projectSource(relativePath: String): String {
    val userDirectory = requireNotNull(System.getProperty("user.dir")) {
        "user.dir system property is unavailable"
    }
    var directory = File(userDirectory).canonicalFile
    repeat(8) {
        val candidate = File(directory, relativePath)
        if (candidate.isFile) return candidate.readText()
        directory = directory.parentFile ?: return@repeat
    }
    error("Project source not found: $relativePath")
}
