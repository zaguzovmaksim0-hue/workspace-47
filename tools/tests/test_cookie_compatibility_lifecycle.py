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


if __name__ == "__main__":
    unittest.main()
