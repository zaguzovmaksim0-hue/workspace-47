package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONObject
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
class WebMessageRouterTest {
    private val router = WebMessageRouter(ProfileId("junta-andalucia"))

    @Test
    fun queuedReviewedUriCannotAcquireSameOriginReloadEpoch() {
        val gate = NativeAfirmaDocumentGate<Any>()
        val owner = Any()
        val old = "0123456789abcdef0123456789abcdef"
        val fresh = "abcdef0123456789abcdef0123456789"
        fun route(id: String): WebBridgeMessage =
            (router.route(
                JSONObject(message("afirma://selectcert")).put("documentId", id).toString(),
                TRUSTED_ORIGIN, true, nativeUriOnly = true,
            ) as WebMessageRouteResult.NativeAccepted).message
        val queued = route(old)
        assertTrue(gate.commit(gate.probe(), owner, 1L, JSONObject.quote(old)))
        assertTrue(gate.matches(owner, 1L, queued.documentId))
        gate.invalidate()
        assertFalse(gate.matches(owner, 2L, queued.documentId))
        assertTrue(gate.commit(gate.probe(), owner, 2L, JSONObject.quote(fresh)))
        assertFalse(gate.matches(owner, 2L, queued.documentId))
        assertFalse(gate.matches(owner, 2L, null))
        assertTrue(gate.matches(owner, 2L, route(fresh).documentId))
    }

    @Test
    fun routesTrustedMainFrameAfirmaMessageUsingTheActualSourceOrigin() {
        val result = router.route(
            rawMessage = message(
                "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj",
            ),
            sourceOrigin = TRUSTED_ORIGIN,
            isMainFrame = true,
        ) as WebMessageRouteResult.Accepted

        assertEquals(REQUEST_ID, result.requestId)
        assertEquals(AfirmaOperation.SIGN, result.request.operation)
        assertEquals("www.juntadeandalucia.es", result.request.origin.host)
    }

    @Test
    fun rejectsMessagesFromSubframesAndKeepsAValidIdForTheReply() {
        val result = router.route(
            rawMessage = message("afirma://selectcert"),
            sourceOrigin = TRUSTED_ORIGIN,
            isMainFrame = false,
        ) as WebMessageRouteResult.Rejected

        assertEquals(REQUEST_ID, result.requestId)
        assertEquals("NOT_MAIN_FRAME", result.errorCode)
    }

    @Test
    fun rejectsUntrustedAndForeignProfileOriginsWithoutReflectingAnUnvalidatedId() {
        listOf(
            Uri.parse("https://evil.example"),
            Uri.parse("https://reg.redsara.es"),
        ).forEach { sourceOrigin ->
            val result = router.route(
                rawMessage = message("afirma://selectcert"),
                sourceOrigin = sourceOrigin,
                isMainFrame = true,
            ) as WebMessageRouteResult.Rejected

            assertNull(result.requestId)
            assertEquals("UNTRUSTED_ORIGIN", result.errorCode)
        }
    }

    @Test
    fun blocksIntentPlayStoreFallbackInsteadOfLaunchingAutoFirma() {
        val result = router.route(
            rawMessage = message(
                "intent://details#Intent;scheme=market;package=es.gob.afirma;end",
            ),
            sourceOrigin = TRUSTED_ORIGIN,
            isMainFrame = true,
        ) as WebMessageRouteResult.Rejected

        assertEquals(REQUEST_ID, result.requestId)
        assertEquals("PLAY_STORE_FALLBACK", result.errorCode)
    }

    private fun message(uri: String): String =
        """{"type":"AFIRMA_URI","requestId":"$REQUEST_ID","uri":"$uri"}"""

    private companion object {
        const val REQUEST_ID = "123e4567-e89b-12d3-a456-426614174000"
        val TRUSTED_ORIGIN: Uri = Uri.parse("https://www.juntadeandalucia.es")
    }
}
