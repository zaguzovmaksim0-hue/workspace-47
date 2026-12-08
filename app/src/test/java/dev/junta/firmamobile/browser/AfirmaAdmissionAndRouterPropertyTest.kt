package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParseErrorCode
import dev.junta.firmamobile.afirma.AfirmaParseResult
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.MiniAppletCallbackAdapter
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningResultEncoder
import java.net.URI
import java.util.UUID
import kotlin.random.Random
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class AfirmaAdmissionAndRouterPropertyTest {
    @Test fun shuffledParametersDecodeExactlyOnceAndKeepLiteralPlus() {
        val parser = UniversalAfirmaUriParser()
        val random = Random(470502)
        repeat(96) {
            val fields = listOf("a%6Cgorithm=SHA256withRSA", "FoRMaT=CAdES", "dato=A+%C3%B1%252B")
            val path = if (random.nextBoolean()) "" else "/"
            val raw = "aFiRmA://sIgN$path?" + fields.shuffled(random).joinToString("&")
            val result = parser.parse(raw, portal) as AfirmaParseResult.Success
            assertEquals(AfirmaOperation.SIGN, result.request.operation)
            assertEquals("A+ñ%2B", result.request.singleValue("dato"))
        }
        listOf("afirma://selectcert/other", "afirma://selectcert:", "afirma://selectcert?id=%FF",
            "afirma://selectcert?id=a%0Ab", "afirma://selectcert#fragment").forEach {
            assertTrue(it, parser.parse(it, portal) is AfirmaParseResult.Failure)
        }
        val count = (0..64).joinToString("&") { "q$it=value" }
        assertEquals(AfirmaParseErrorCode.TOO_MANY_PARAMETERS,
            (parser.parse("afirma://selectcert?$count", portal) as AfirmaParseResult.Failure).code)
    }

    @Test fun retrievalRequiresBothPublicHttpsOriginAndTheRightAuthority() {
        val random = Random(470512)
        repeat(48) {
            val port = random.nextInt(1024, 65535)
            val origin = portal.copy(port = port)
            val target = URI("https://portal.example:$port/retrieve")
            assertTrue(UniversalAfirmaRetrievalPolicy.accepts(target, origin))
            assertFalse(UniversalAfirmaRetrievalPolicy.accepts(target, portal))
            val official = URI("https://afirma.redsara.es/afirma-signature-retriever/RetrieveService")
            assertTrue(UniversalAfirmaRetrievalPolicy.accepts(official, origin))
            assertFalse(UniversalAfirmaRetrievalPolicy.accepts(official, origin.copy(host = "localhost")))
        }
    }

    @Test fun staleReservationsCannotDisplaceLiveWorkAndCancellationRevokesResponseClaim() {
        val random = Random(470522)
        repeat(48) {
            val owner = Any()
            val gate = NativeAfirmaAdmission<Any>()
            val epoch = random.nextLong(2, 100000)
            fun token(ver: Long, view: Any = owner) =
                NativeAfirmaAdmission.Reservation(view, ver, "https://portal.example")
            val live = token(epoch)
            assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(live, "first", null, true, false))
            listOf(token(epoch - 1), token(epoch, Any())).shuffled(random).forEach {
                assertEquals(NativeAfirmaOutcome.Rejected, gate.reserve(it, "late", null, true, false))
            }
            assertEquals(NativeAfirmaOutcome.Rejected, gate.reserve(token(epoch + 1), "busy", null, true, true))
            assertTrue(gate.owns(live))
            gate.cancelPreparation()
            assertFalse(gate.claimResponse(live, "late"))
            assertTrue(gate.isDuplicate(live, "first"))
            val deferred = token(epoch)
            assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(deferred, "second", null, true, false))
            gate.release(deferred)
            assertTrue(gate.claimResponse(deferred, "response"))
        }
    }

    @Test fun onlyLatestProbeCanBindAndAnExistingBindingCannotChangeWithoutInvalidation() {
        val random = Random(470532)
        val owner = Any()
        val gate = NativeAfirmaDocumentGate<Any>()
        repeat(64) { epoch ->
            val ids = List(2) { UUID(random.nextLong(), random.nextLong()).toString().replace("-", "") }
            val stale = gate.probe()
            val current = gate.probe()
            assertFalse(gate.commit(stale, owner, epoch.toLong(), JSONObject.quote(ids[0])))
            assertTrue(gate.commit(current, owner, epoch.toLong(), JSONObject.quote(ids[1])))
            assertFalse(gate.commit(current, owner, epoch.toLong(), JSONObject.quote(ids[0])))
            assertTrue(gate.matches(owner, epoch.toLong(), ids[1]))
            assertFalse(gate.commit(gate.probe(), owner, epoch.toLong(), JSONObject.quote(ids[0])))
            assertFalse(gate.isReady(owner, epoch.toLong()))
            gate.invalidate()
            assertFalse(gate.commit(gate.probe(), owner, epoch + 1L, JSONObject.quote(ids[1])))
        }
    }

    @Test fun nativeRecognitionIsNotAuthorizationForUnsupportedFileOperations() {
        val router = WebMessageRouter(profile)
        val random = Random(470542)
        listOf("sign", "cosign", "countersign", "batch", "selectcert", "save", "signandsave").shuffled(random).forEach {
            val message = envelope("aFiRmA://${it.uppercase()}/?id=A1")
            assertTrue(router.route(message, source, true, true) is WebMessageRouteResult.NativeAccepted)
        }
        listOf("load", "loaddata").forEach {
            val refusal = router.route(envelope("afirma://$it?id=A1"), source, true, true)
            assertTrue(refusal is WebMessageRouteResult.Rejected)
        }
        val noNonce = JSONObject(envelope()).apply { remove("documentId") }.toString()
        assertTrue(router.route(noNonce, source, true, true) is WebMessageRouteResult.Rejected)
        assertTrue(WebMessageProtocol.parse(noNonce, source, profile) is WebMessageParseResult.Success)
    }

    @Test fun ambiguousOrIllTypedEnvelopesFailBeforeAnyTrustedRequestIdIsReturned() {
        val random = Random(470552)
        val message = envelope()
        val malformed = listOf(
            message.dropLast(1) + ",\"requestId\":\"$requestId\"}",
            message + " true",
            JSONObject(message).put("documentId", 7).toString(),
            JSONObject(message).put("documentId", "not-a-nonce").toString(),
            JSONObject(message).put("uri", JSONObject()).toString(),
        )
        val router = WebMessageRouter(profile)
        malformed.shuffled(random).forEach {
            val rejected = router.route(it, source, true, true) as WebMessageRouteResult.Rejected
            assertNull(rejected.requestId)
        }
        val notAnOrigin = Uri.parse("$source/document")
        assertTrue(WebMessageProtocol.parse(message, notAnOrigin, profile) is WebMessageParseResult.Failure)
    }

    @Test fun replyRechecksDocumentAfterEncodingAndClearsBytesOnce() {
        val random = Random(470562)
        repeat(20) {
            var current = true
            val delegate = MiniAppletCallbackAdapter()
            val encoder = object : SigningResultEncoder by delegate {
                override fun encodeSuccess(
                    requestId: UUID, signatureBase64: String, certificateBase64: String,
                ): String {
                    current = false
                    return delegate.encodeSuccess(requestId, signatureBase64, certificateBase64)
                }
                override fun encodeError(requestId: UUID, code: SigningErrorCode): String {
                    current = false
                    return delegate.encodeError(requestId, code)
                }
            }
            var posted = 0
            var terminal = 0
            val channel = MiniAppletReplyChannel(requestId, { posted++ }, { terminal++ }, { current }, encoder)
            if (it % 2 == 0) {
                val cert = random.nextBytes(12)
                val bytes = random.nextBytes(12)
                assertFalse(channel.success(LocalSignature(bytes), cert))
                assertTrue(bytes.all { b -> b == 0.toByte() } && cert.all { b -> b == 0.toByte() })
            } else assertFalse(channel.failure(SigningErrorCode.USER_CANCELLED))
            assertFalse(channel.abandon())
            assertEquals(0, posted)
            assertEquals(1, terminal)
        }
    }

    @Test fun mismatchedBatchReplyIsNeverCompletedEvenWithAnError() {
        val random = Random(470572)
        val routes = BatchBridgeSigningRoutes(BuiltInSiteProfiles.runtimeRegistry)
        repeat(24) {
            var output = 0
            val other = MelillaBatchReplyChannel(UUID(random.nextLong(), random.nextLong()), { output++ })
            val request = MelillaBatchBridgeRequest(
                requestId, requestId, "", "", "id", "SHA256withRSA", "CAdES", "sign", false, emptyList(),
                ProfileId(MelillaBatchBridgeAdapter.PROFILE_ID), portal, 1L,
            )
            val refusal = checkNotNull(routes.dispatch(request, other))
            assertNull(refusal.normalized)
            assertFalse(refusal.replySink.failure(SigningErrorCode.INVALID_REQUEST))
            assertEquals(0, output)
            assertTrue(other.abandon())
        }
    }

    private val source = Uri.parse("https://www.juntadeandalucia.es")
    private val profile = ProfileId("junta-andalucia")
    private val portal = TrustedOrigin("https", "portal.example", 443)
    private val requestId = UUID.fromString("123e4567-e89b-42d3-a456-426614174000")
    private fun envelope(uri: String = "afirma://selectcert"): String = JSONObject()
        .put("type", "AFIRMA_URI").put("requestId", requestId.toString())
        .put("documentId", "0123456789abcdef0123456789abcdef").put("uri", uri).toString()
}
