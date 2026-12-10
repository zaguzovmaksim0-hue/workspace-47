package dev.junta.firmamobile.browser

import android.net.Uri
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewOutcomeReceiver
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.SanitizedLogger
import java.nio.charset.StandardCharsets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class WebMessageBridgeEuskadiClientAuthTest {
    private val profileId = ProfileId(EuskadiClientAuthPostBridgeAdapter.PROFILE_ID)

    @Test
    fun exactEuskadiEnvelopeRoutesThroughBridgeWithoutFallingIntoGenericRouter() {
        var accepted: EuskadiClientAuthPostBridgeRequest? = null
        val adapter = EuskadiClientAuthPostBridgeAdapter(
            profileRegistry = BuiltInSiteProfiles.qaRegistry,
            activeProfileId = { profileId },
            monotonicNanos = { 1_000_000L },
        )
        val bridge = WebMessageBridge(
            profileId = profileId,
            logger = SanitizedLogger(),
            onAfirmaRequest = {},
            onEuskadiClientAuthPostRequest = { request, _ -> accepted = request },
            router = WebMessageRouter(ProfileId("junta-andalucia")),
            activeProfileId = { profileId },
            euskadiClientAuthPostBridgeAdapter = adapter,
            currentNavigationEpoch = { 11L },
            currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
        )

        bridge.receiveForTest(validEnvelope(), mainFrame = true)

        assertNotNull(accepted)
        val request = checkNotNull(accepted)
        assertEquals(profileId, request.authorized.profileId)
        assertEquals(EuskadiClientAuthPostBridgeAdapter.TARGET_URL, request.authorized.target.toASCIIString())
        try {
            assertEquals(
                "request=opaque-token&x_correlation_id=5df82aa2-af47-4f78-b67d-bd958e41ee81",
                request.postBody.toString(StandardCharsets.UTF_8),
            )
        } finally {
            request.postBody.fill(0)
        }
    }

    @Test
    fun subframeEnvelopeIsRejectedBeforeCallback() {
        var accepted: EuskadiClientAuthPostBridgeRequest? = null
        val posted = mutableListOf<String>()
        val bridge = WebMessageBridge(
            profileId = profileId,
            logger = SanitizedLogger(),
            onAfirmaRequest = {},
            onEuskadiClientAuthPostRequest = { request, _ -> accepted = request },
            activeProfileId = { profileId },
            euskadiClientAuthPostBridgeAdapter = EuskadiClientAuthPostBridgeAdapter(
                profileRegistry = BuiltInSiteProfiles.qaRegistry,
                activeProfileId = { profileId },
                monotonicNanos = { 1_000_000L },
            ),
            currentNavigationEpoch = { 11L },
            currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
        )

        bridge.receiveForTest(validEnvelope(), mainFrame = false, replyProxy = recordingReplyProxy(posted))

        assertNull(accepted)
        assertEquals(1, posted.size)
        val payload = JSONObject(posted.single())
        assertEquals("EUSKADI_CLIENT_AUTH_POST_SETTLED", payload.getString("type"))
        assertEquals("9736cbef-2cf7-4d72-ae4e-c5efabc2a120", payload.getString("requestId"))
        assertEquals("REJECTED", payload.getString("status"))
    }

    @Test
    fun deniedAdmissionAndNativeLifecycleSettlementReportCorrelatedTerminalOutcome() {
        val posted = mutableListOf<String>()
        val bridge = WebMessageBridge(
            profileId = profileId,
            logger = SanitizedLogger(),
            onAfirmaRequest = {},
            onEuskadiClientAuthPostRequest = { request, reply ->
                request.postBody.fill(0)
                reply.settle(EuskadiClientAuthPostSettlementStatus.REJECTED)
                // Duplicate settlement must be ignored.
                reply.settle(EuskadiClientAuthPostSettlementStatus.COMPLETED)
            },
            activeProfileId = { profileId },
            euskadiClientAuthPostBridgeAdapter = EuskadiClientAuthPostBridgeAdapter(
                profileRegistry = BuiltInSiteProfiles.qaRegistry,
                activeProfileId = { profileId },
                monotonicNanos = { 1_000_000L },
            ),
            currentNavigationEpoch = { 11L },
            currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
        )

        bridge.receiveForTest(validEnvelope(), mainFrame = true, replyProxy = recordingReplyProxy(posted))

        assertEquals(1, posted.size)
        val payload = JSONObject(posted.single())
        assertEquals("EUSKADI_CLIENT_AUTH_POST_SETTLED", payload.getString("type"))
        assertEquals("9736cbef-2cf7-4d72-ae4e-c5efabc2a120", payload.getString("requestId"))
        assertEquals("REJECTED", payload.getString("status"))
    }

    @Test
    fun bridgeAbandonDoesNotForgeCancellationBeforeNativeOwnerSettles() {
        val posted = mutableListOf<String>()
        var ownedReply: EuskadiClientAuthPostReplyChannel? = null
        val bridge = WebMessageBridge(
            profileId = profileId,
            logger = SanitizedLogger(),
            onAfirmaRequest = {},
            onEuskadiClientAuthPostRequest = { request, reply ->
                request.postBody.fill(0)
                ownedReply = reply
            },
            activeProfileId = { profileId },
            euskadiClientAuthPostBridgeAdapter = EuskadiClientAuthPostBridgeAdapter(
                profileRegistry = BuiltInSiteProfiles.qaRegistry,
                activeProfileId = { profileId },
                monotonicNanos = { 1_000_000L },
            ),
            currentNavigationEpoch = { 11L },
            currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
        )

        bridge.receiveForTest(validEnvelope(), mainFrame = true, replyProxy = recordingReplyProxy(posted))
        assertNotNull(ownedReply)

        // Closing the bridge lease during dedicated TLS handoff must not forge CANCELLED.
        val abandon = WebMessageBridge::class.java.getDeclaredMethod("abandonAllMiniAppletRequests")
        abandon.isAccessible = true
        abandon.invoke(bridge)
        assertEquals(0, posted.size)

        // Native owner later settles COMPLETED when dedicated TLS returns.
        checkNotNull(ownedReply).settle(EuskadiClientAuthPostSettlementStatus.COMPLETED)
        assertEquals(1, posted.size)
        val payload = JSONObject(posted.single())
        assertEquals("EUSKADI_CLIENT_AUTH_POST_SETTLED", payload.getString("type"))
        assertEquals("9736cbef-2cf7-4d72-ae4e-c5efabc2a120", payload.getString("requestId"))
        assertEquals("COMPLETED", payload.getString("status"))
    }

    @Test
    fun staleDeferredCallbackDoesNotSettleReplacementOperation() {
        val slot = EuskadiClientAuthPostSettlementSlot()
        val posted1 = mutableListOf<String>()
        val posted2 = mutableListOf<String>()
        var epoch = 11L
        val bridge = WebMessageBridge(
            profileId = profileId,
            logger = SanitizedLogger(),
            onAfirmaRequest = {},
            onEuskadiClientAuthPostRequest = { request, reply ->
                request.postBody.fill(0)
                slot.adopt(reply)
            },
            activeProfileId = { profileId },
            euskadiClientAuthPostBridgeAdapter = EuskadiClientAuthPostBridgeAdapter(
                profileRegistry = BuiltInSiteProfiles.qaRegistry,
                activeProfileId = { profileId },
                monotonicNanos = { 1_000_000L },
            ),
            currentNavigationEpoch = { epoch },
            currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
        )

        val reqId1 = "9736cbef-2cf7-4d72-ae4e-c5efabc2a120"
        val reqId2 = "11111111-2222-4333-8444-555555555555"
        val corrId1 = "5df82aa2-af47-4f78-b67d-bd958e41ee81"
        val corrId2 = "6ea93bb3-bf58-4a89-a78e-ce069f52ff92"
        bridge.receiveForTest(
            validEnvelope(reqId1, corrId1),
            mainFrame = true,
            replyProxy = recordingReplyProxy(posted1),
        )
        val capturedOp1 = slot.currentReply()
        assertNotNull(capturedOp1)

        // Operation 1 is retired and replaced by Operation 2 before Op1's deferred cleanup runs.
        slot.settleCurrent(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        assertEquals(1, posted1.size)
        assertEquals("CANCELLED", JSONObject(posted1.single()).getString("status"))

        epoch = 12L
        bridge.receiveForTest(
            validEnvelope(reqId2, corrId2),
            mainFrame = true,
            replyProxy = recordingReplyProxy(posted2),
        )
        val capturedOp2 = slot.currentReply()
        assertNotNull(capturedOp2)

        // Stale deferred callback for Operation 1 fires and must NOT disturb Operation 2.
        slot.settleExpected(capturedOp1, EuskadiClientAuthPostSettlementStatus.FAILED)
        assertEquals(1, posted1.size)
        assertEquals(0, posted2.size)
        assertEquals(capturedOp2, slot.currentReply())

        // Operation 2 subsequently completes with its own correlated terminal result.
        slot.settleExpected(capturedOp2, EuskadiClientAuthPostSettlementStatus.COMPLETED)
        assertEquals(1, posted2.size)
        val payload2 = JSONObject(posted2.single())
        assertEquals("EUSKADI_CLIENT_AUTH_POST_SETTLED", payload2.getString("type"))
        assertEquals(reqId2, payload2.getString("requestId"))
        assertEquals("COMPLETED", payload2.getString("status"))
    }

    private fun WebMessageBridge.receiveForTest(
        rawMessage: String,
        mainFrame: Boolean,
        replyProxy: JavaScriptReplyProxy = NoopReplyProxy,
    ) {
        val method = WebMessageBridge::class.java.getDeclaredMethod(
            "receive",
            WebMessageCompat::class.java,
            Uri::class.java,
            Boolean::class.javaPrimitiveType,
            JavaScriptReplyProxy::class.java,
        )
        method.isAccessible = true
        method.invoke(
            this,
            WebMessageCompat(rawMessage),
            Uri.parse(EuskadiClientAuthPostBridgeAdapter.IZENPE_ORIGIN),
            mainFrame,
            replyProxy,
        )
    }

    private fun recordingReplyProxy(messages: MutableList<String>): JavaScriptReplyProxy =
        object : JavaScriptReplyProxy() {
            override fun postMessage(message: String) { messages += message }
            override fun postMessage(message: ByteArray) = Unit
            override fun executeJavaScript(
                javaScript: String,
                receiver: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?,
            ) = Unit
        }

    private fun validEnvelope(
        requestId: String = "9736cbef-2cf7-4d72-ae4e-c5efabc2a120",
        correlationId: String = "5df82aa2-af47-4f78-b67d-bd958e41ee81",
    ): String = JSONObject()
        .put("type", "EUSKADI_CLIENT_AUTH_POST")
        .put("profileId", EuskadiClientAuthPostBridgeAdapter.PROFILE_ID)
        .put("requestId", requestId)
        .put("method", "POST")
        .put("contentType", EuskadiClientAuthPostBridgeAdapter.FORM_CONTENT_TYPE)
        .put("targetUrl", EuskadiClientAuthPostBridgeAdapter.TARGET_URL)
        .put("request", "opaque-token")
        .put("x_correlation_id", correlationId)
        .toString()

    private object NoopReplyProxy : JavaScriptReplyProxy() {
        override fun postMessage(message: String) = Unit
        override fun postMessage(message: ByteArray) = Unit
        override fun executeJavaScript(
            script: String,
            resultCallback: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?,
        ) = Unit
    }
}
