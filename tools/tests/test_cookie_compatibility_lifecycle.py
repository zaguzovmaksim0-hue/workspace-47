"""Source-level wiring checks; runtime ownership is covered by Robolectric."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src/main/java/dev/junta/firmamobile"


class CookieCompatibilityLifecycleTest(unittest.TestCase):
    def test_stop_and_expired_return_revoke_without_reconfirming(self):
        screen = (SRC / "ui/BrowserScreen.kt").read_text()
        stop = screen.split("if (event == Lifecycle.Event.ON_STOP)", 1)[1]
        stop, start = stop.split("event == Lifecycle.Event.ON_START", 1)
        self.assertIn("val expectedReturn = popupStack.externalReturn.onStop(currentMayRetainExternalReturn)", stop)
        self.assertIn("thirdPartyCookies?.onBackground(expectedReturn)", stop)
        self.assertIn("thirdPartyCookies?.onBackground(returnStillValid)", start)
        self.assertNotIn("thirdPartyCookies?.confirm(", start)
        self.assertIn("selectedServiceId,\n                validatedEntryUrl,\n                clientAuthGrant", screen)

    def test_popup_handoff_stays_bound_to_original_owner(self):
        screen = (SRC / "ui/BrowserScreen.kt").read_text()
        popup = (SRC / "browser/BrowserPopupTransport.kt").read_text()
        self.assertIn("TrustedJuntaWebView(context, popupParentCookies, cookieHandoff)", screen)
        self.assertIn("val popupParentCookies = remember(popupTransport) { popupTransport?.parentCookies }", screen)
        self.assertIn("webView.thirdPartyCookies.admitPopupAttachment(popupParentCookies)", screen)
        self.assertIn("?.admitPopupAttachment(cookies)", popup)
        self.assertIn("native.webView = child", popup)
        self.assertIn("pending.sendToTarget()", popup)
        self.assertNotIn("webView.thirdPartyCookies.reset()\n                                activePopup", screen)

    def test_root_cookie_handoff_is_only_armed_after_authorized_tls_transitions(self):
        screen = (SRC / "ui/BrowserScreen.kt").read_text()
        prepare = screen.split("fun beginClientAuthPreparation(", 1)[1].split(
            "fun retryProcessClientCertClear(", 1
        )[0]
        self.assertIn("clientAuthGrant = grant\n                            armRootCookieHandoff(owner, grant)", prepare)
        self.assertIn("grant.authorized.isExpiredOrInvalid()", prepare)
        terminal = screen.split("onTerminalReturnUrl = terminalReturn@{", 1)[1].split(
            "dedicatedClientRef.set(client)", 1
        )[0]
        self.assertIn("!isTopOwner(webView)", terminal)
        self.assertIn("clientAuthGrant != tlsGrant", terminal)
        self.assertIn("armRootCookieHandoff(webView, null)", terminal)
        self.assertLess(terminal.index("advanceNavigationEpoch()"), terminal.index("armRootCookieHandoff("))
        release = screen.split("fun releaseWebView(", 1)[1].split("fun goBack()", 1)[0]
        self.assertIn("final || !webView.thirdPartyCookies.retireForHandoff(token)", release)
        self.assertIn("webView.thirdPartyCookies.reset(close = true)", release)
        stop = screen.split("if (event == Lifecycle.Event.ON_STOP)", 1)[1].split(
            "event == Lifecycle.Event.ON_START", 1
        )[0]
        self.assertIn("pendingCookieHandoff.getAndSet(null)?.cancel()", stop)
        self.assertIn("dedicatedOwnerEpoch.bind(webView)", screen)

    def test_real_certificate_challenge_still_has_separate_confirmation(self):
        screen = (SRC / "ui/BrowserScreen.kt").read_text()
        adapter = (SRC / "browser/HttpAuthWebViewClient.kt").read_text()
        self.assertIn("!view.thirdPartyCookies.admitCertificateOrPopup()", adapter)
        self.assertIn("else delegate.onReceivedClientCertRequest(view, request)", adapter)
        self.assertIn("interactiveClientAuth.confirm(prompt.token)", screen)
        self.assertIn("ClientAuthConfirmationDialog(", screen)

    def test_scope_is_checked_before_normal_admission_and_page_start(self):
        client = (SRC / "browser/JuntaWebViewClient.kt").read_text()
        cookie = (SRC / "browser/SessionThirdPartyCookies.kt").read_text()
        scope = (SRC / "browser/CookiePortalFlow.kt").read_text()
        self.assertIn("cookieNavigationBlocked(view, request", client)
        self.assertIn("redirect = request.isRedirect", scope)
        self.assertIn("!view.thirdPartyCookies.admitTopLevelNavigation(url)", client)
        self.assertIn("root.portalScope?.permits", cookie)
        self.assertIn("if (explicitOtherStart || differentPortal) return false", scope)
        self.assertIn("restartUrl = url.takeIf", cookie)

    def test_redirect_flag_cannot_authorize_unregistered_origin(self):
        scope = (SRC / "browser/CookiePortalFlow.kt").read_text()
        permits = scope.split("fun permits(", 1)[1].split(
            "private fun isSharedIdentityProvider", 1
        )[0]
        self.assertIn("if (explicitOtherStart || differentPortal) return false", permits)
        self.assertIn("origin == anchor || origin == current || matching != null ||", permits)
        self.assertIn("isSharedIdentityProvider(origin)", permits)
        self.assertNotRegex(permits, r"\|\|\s*redirect\b")
        self.assertNotRegex(permits, r"if\s*\(redirect\)")
        self.assertIn("origin.port == HTTPS_PORT && origin.host in sharedIdentityProviders", scope)

    def test_popup_start_only_allows_blank_not_unverified_real_targets(self):
        cookie = (SRC / "browser/SessionThirdPartyCookies.kt").read_text()
        admission = cookie.split("fun admitTopLevelNavigation(", 1)[1].split(
            "var acceptanceEnabled", 1
        )[0]
        self.assertIn('url == "about:blank" && popupStart -> true', admission)
        self.assertIn("val verifiedStart = handoffDestination == url || verifiedTlsContinuation", admission)
        self.assertNotRegex(admission, r"popupStart\s*\|\|")
        self.assertLess(admission.index("popupStart = false"), admission.index("currentOrigin ="))
        self.assertIn("verifiedStart || root.portalScope?.permits(target, currentOrigin, redirect) == true", admission)
        self.assertLess(admission.index("root.portalScope?.permits"), admission.index("currentOrigin ="))
        self.assertIn("revokeSession()", admission)

    def test_dedicated_ssl_revokes_exact_owner_without_clearing_binding(self):
        client = (SRC / "browser/ClientAuthWebViewClient.kt").read_text()
        ssl = client.split("override fun onReceivedSslError", 1)[1].split(
            "override fun onRenderProcessGone", 1
        )[0]
        self.assertIn("handler.cancel()", ssl)
        self.assertIn("abandon()", ssl)
        self.assertIn("if (ownsRenderer(view))", ssl)
        self.assertIn("thirdPartyCookies?.revokeSession()", ssl)
        self.assertNotIn("synchronized", ssl)
        self.assertNotIn("ownerBinding =", ssl)

    def test_crashed_view_is_marked_before_revocation_and_cleanup_skips_native_calls(self):
        screen = (SRC / "ui/BrowserScreen.kt").read_text()
        cookie = (SRC / "browser/SessionThirdPartyCookies.kt").read_text()
        network = (SRC / "browser/CookieNetworkWebView.kt").read_text()
        crash = screen.split("override fun onRenderProcessGone", 1)[1].split(
            "override fun onTopLevelNavigationStarted", 1
        )[0]
        self.assertLess(crash.index("markRendererGone()"), crash.index("revokeSession()"))
        prepare = cookie.split("fun prepareForCleanup()", 1)[1].split("companion object", 1)[0]
        self.assertLess(prepare.index("revokeNativeCookieLease()"), prepare.index("if (view.rendererGone)"))
        self.assertLess(prepare.index("if (view.rendererGone)"), prepare.index("setAcceptance(false)"))
        self.assertLess(network.index("if (rendererGone) return true"), network.index("stopLoading()"))


if __name__ == "__main__":
    unittest.main()
