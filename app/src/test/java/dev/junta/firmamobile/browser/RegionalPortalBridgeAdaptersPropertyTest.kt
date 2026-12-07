package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.signing.SigningErrorCode
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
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
class RegionalPortalBridgeAdaptersPropertyTest {
    @Test
    fun onlyTheOwningXmlOrJsonBatchCanCancelAndThePageMayStartAnotherRequest() {
        val random = Random(20261207)
        val document = "123e4567-e89b-42d3-a456-426614174061"
        for (portal in portals()) {
            val owner = syntheticId(random)
            val operation = portal.message.put("requestId", owner).put("documentId", document)
            assertTrue(portal.route(operation.toString(), 9L) is MelillaBatchBridgeRouteResult.Accepted)
            val cancel = JSONObject().put("type", portal.cancel).put("documentId", document)
            repeat(8) {
                cancel.put("requestId", syntheticId(random))
                assertTrue(portal.route(cancel.toString(), 9L) is MelillaBatchBridgeRouteResult.Rejected)
            }
            cancel.put("requestId", owner)
            assertTrue(portal.route(cancel.toString(), 8L) is MelillaBatchBridgeRouteResult.Rejected)
            assertTrue(portal.route(cancel.toString(), 9L) is MelillaBatchBridgeRouteResult.Cancelled)
            assertTrue(portal.route(operation.toString(), 9L) is MelillaBatchBridgeRouteResult.Rejected)
            operation.put("requestId", syntheticId(random))
            assertTrue(portal.route(operation.toString(), 9L) is MelillaBatchBridgeRouteResult.Accepted)
        }
    }

    @Test
    fun replyIsDataAndNotSourceCodeForAnyGeneratedPortalString() {
        val random = Random(28411)
        val marks = listOf("cañón", "\\", "\"", "\u2028", "\u2029", "</script>", "日本語", "\n", "[]{}")
        repeat(40) {
            val title = List(random.nextInt(1, 28)) { marks.random(random) }.joinToString("")
            val original = JSONObject().put("title", title).toString()
            val wire = mutableListOf<String>()
            val channel = MelillaBatchReplyChannel(ID, wire::add)
            assertTrue(channel.success(original))
            val payload = JSONObject(wire.single()).getString("validationResponse")
            assertEquals(original, payload)
            assertEquals(title, JSONObject(payload).getString("title"))
            assertFalse(channel.failure(SigningErrorCode.NAVIGATION_CHANGED))
        }
    }

    @Test
    fun navigatingDuringEncodingDropsTheBatchOrCertificateAtThePointOfDelivery() {
        val wire = mutableListOf<String>()
        var checks = 0
        val batch = MelillaBatchReplyChannel(ID, wire::add, canDeliver = { ++checks == 1 })
        assertFalse(batch.success("""{"result":"ok"}"""))
        checks = 0
        val certificate = CertificateSelectionReplyChannel(ID, wire::add, canDeliver = { ++checks == 1 })
        val bytes = byteArrayOf(1, 2, 3)
        assertFalse(certificate.success(bytes))
        assertArrayEquals(ByteArray(bytes.size), bytes)
        assertTrue(wire.isEmpty())
    }

    @Test
    fun boundedStandardBase64AcceptsARegularXmlReplyAndRejectsBadFraming() {
        val body = "<resultado>" + "x".repeat(12_000) + "</resultado>"
        val encoded = Base64.getEncoder().encodeToString(body.encodeToByteArray())
        val wire = mutableListOf<String>()
        fun reply() = MelillaBatchReplyChannel(ID, wire::add, validationMode = BatchReplyValidationMode.BASE64_XML)
        assertTrue(reply().success(encoded))
        listOf("", "A", "A???", "AAA=", "A".repeat(MelillaBatchBridgeAdapter.MAX_MESSAGE_CHARS + 4)).forEach {
            assertFalse(reply().success(it))
        }
        assertEquals(1, wire.size)
    }

    @Test
    fun nestingIsBoundedBeforeTreeParsingAndObjectKeysMustBeUnique() {
        val random = Random(130721)
        repeat(64) {
            val depth = random.nextInt(1, 37)
            val label = JSONObject.quote("string containing [ { ] } and a quote \"")
            val nested = "[".repeat(depth) + label + "]".repeat(depth)
            assertEquals(depth < 16, RegionalBridgeJson.keys("""{"sample":$nested}""") == setOf("sample"))
        }
        assertNull(RegionalBridgeJson.keys("""{"name":"a","name":"b"}"""))
        assertNull(RegionalBridgeJson.keys("""{"rows":[{"count":1,"count":2}]}"""))
    }

    @Test
    fun staleWarmupTimeoutOrFinishCannotCompleteANewAttempt() {
        val random = Random(91201)
        repeat(24) {
            val epoch = random.nextLong(3L, 4000L)
            val base = IfefSessionWarmup.WARMUP_URL
            val target = base + "portalCiudadano/sede/" + random.nextInt() + ".do"
            val callbacks = mutableListOf<() -> Unit>()
            val loads = mutableListOf<String>()
            val controller = IfefSessionWarmupController(callbacks::add, loads::add)
            assertTrue(controller.startIfEligible(target, epoch))
            controller.onNavigationStarted(base + "otra", epoch + 1)
            assertTrue(controller.startIfEligible(target, epoch + 2))
            callbacks.first().invoke()
            controller.onPageFinished(base, epoch)
            assertEquals(listOf(base, base), loads)
            controller.onNavigationStarted(base, epoch + 2)
            val redirect = base + "portalCiudadano/portal/entidades.do?ent_id=5"
            controller.onNavigationStarted(redirect, epoch + 3)
            controller.onPageFinished(base, epoch + 4)
            assertFalse(controller.warmed)
            controller.onPageFinished(redirect, epoch + 4)
            callbacks.last().invoke()
            assertEquals(listOf(base, base, target), loads)
        }
    }

    @Test
    fun regionalWarmupAndCosmeticPatchOnlyApplyToTheExpectedDocument() {
        val random = Random(3892)
        repeat(36) {
            val port = random.nextInt(1024, 65535)
            assertFalse(IfefSessionWarmup.isWarmupChainUrl("https://sedeelectronica.ifef.es:$port/"))
            assertFalse(OfvirtualPageCompatibility.appliesTo("https://ws072.juntadeandalucia.es:$port/ofvirtual/x"))
        }
        assertTrue(IfefSessionWarmup.isWarmupChainUrl("https://sedeelectronica.ifef.es:443/"))
        assertFalse(IfefSessionWarmup.isWarmupChainUrl("https://user@sedeelectronica.ifef.es/"))
        assertFalse(OfvirtualPageCompatibility.appliesTo("https://user@ws072.juntadeandalucia.es/ofvirtual/x"))
        assertFalse(OfvirtualPageCompatibility.appliesTo("https://ws072.juntadeandalucia.es/ofvirtual/../otra/x"))
        assertTrue(OfvirtualPageCompatibility.appliesTo("https://ws072.juntadeandalucia.es:443/ofvirtual/x"))
    }

    @Test
    fun onlyACompleteSerializedOriginAndUsableNavigationEpochAreAccepted() {
        val random = Random(630528)
        val hosts = listOf("intranet.caib.es", "sede.deputacionlugo.org", "sede.melilla.es", "portafirmas.dival.es")
        for (host in hosts) {
            val exact = "https://$host"
            assertTrue(Uri.parse(exact).isRegionalHttpsOrigin(host))
            assertTrue(Uri.parse("$exact:443").isRegionalHttpsOrigin(host))
            val invalid = listOf(":", ":port", ":443/", "?x=1", "#fragment", ":8443")
            repeat(17) {
                val suffix = invalid.random(random)
                assertFalse(Uri.parse(exact + suffix).isRegionalHttpsOrigin(host))
            }
        }
        assertFalse(Long.MAX_VALUE.isUsablePortalEpoch())
        assertFalse((-1L).isUsablePortalEpoch())
        assertTrue(0L.isUsablePortalEpoch())
        assertTrue((Long.MAX_VALUE - 1).isUsablePortalEpoch())
    }

    private data class Portal(
        val message: JSONObject,
        val cancel: String,
        val route: (String, Long) -> MelillaBatchBridgeRouteResult,
    )

    private fun portals(): List<Portal> {
        val caib = CaibBatchBridgeAdapter(activeProfileId = { ProfileId(CaibBatchBridgeAdapter.PROFILE_ID) })
        val lugo = LugoBatchBridgeAdapter(activeProfileId = { ProfileId(LugoBatchBridgeAdapter.PROFILE_ID) })
        val melilla = MelillaBatchBridgeAdapter(activeProfileId = { ProfileId(MelillaBatchBridgeAdapter.PROFILE_ID) })
        return listOf(
            Portal(caibEnvelope(), CaibBatchBridgeAdapter.CANCEL_TYPE) { raw, epoch ->
                caib.route(raw, Uri.parse(CaibBatchBridgeAdapter.SOURCE_ORIGIN), true, epoch)
            },
            Portal(lugoEnvelope(), LugoBatchBridgeAdapter.CANCEL_TYPE) { raw, epoch ->
                lugo.route(raw, Uri.parse(LugoBatchBridgeAdapter.SOURCE_ORIGIN), true, epoch)
            },
            Portal(melillaEnvelope(), "MINIAPPLET_BATCH_CANCEL") { raw, epoch ->
                melilla.route(raw, Uri.parse(MelillaBatchBridgeAdapter.SOURCE_ORIGIN), true, epoch)
            },
        )
    }

    private fun caibEnvelope(): JSONObject {
        val token = CaibBatchSigningAdapterTest.TOKEN
        val origin = CaibBatchBridgeAdapter.SOURCE_ORIGIN
        val base = "$origin/portafibback/public/signmodule/requestPlugin/$token/-1/"
        return JSONObject().put("type", CaibBatchBridgeAdapter.TYPE)
            .put("batchXml", CaibBatchSigningAdapterTest.BATCH_B64)
            .put("batchPreSignerUrl", base + "BatchPresigner").put("batchPostSignerUrl", base + "BatchPostsigner")
            .put("extraProperties", CaibBatchBridgeAdapter.extraProperties(CaibBatchSigningAdapterTest.SIGN_ID))
    }

    private fun lugoEnvelope(): JSONObject {
        val origin = LugoBatchBridgeAdapter.SOURCE_ORIGIN
        val session = "A1B2C3D4E5F60718293A4B5C6D7E8F90"
        val policy = LugoBatchBridgeAdapter.EXTRA_PROPERTIES
        val hash = Base64.getEncoder().encodeToString(ByteArray(32))
        val extra = Base64.getEncoder().encodeToString(policy.encodeToByteArray())
        val xml = """<signbatch stoponerror="true" algorithm="SHA256withRSA"><singlesign Id="1786890375115325">""" +
            "<datasource>$hash</datasource><format>CAdES</format><suboperation>sign</suboperation>" +
            "<extraparams>$extra</extraparams><signsaver>" +
            "<class>es.guadaltel.framework.clientsigner.servlet.batch.util.SignSaverFile</class>" +
            "<config/></signsaver></singlesign></signbatch>"
        return JSONObject().put("type", LugoBatchBridgeAdapter.TYPE)
            .put("batchXml", Base64.getEncoder().encodeToString(xml.encodeToByteArray())).put("extraProperties", policy)
            .put("batchPreSignerUrl", "$origin/opencms/clientsigner/BatchPresigner/service/$session")
            .put("batchPostSignerUrl", "$origin/opencms/clientsigner/BatchPostsigner/service/$session")
    }

    private fun melillaEnvelope(): JSONObject {
        val base = MelillaBatchBridgeAdapter.SOURCE_ORIGIN + "/sta/AutofirmaLote/"
        val operation = "runtime-operation-1"
        val doc = "runtime-document-1"
        val entry = JSONObject().put("id", doc).put("datareference", base + "getdata/$operation/$doc")
        return JSONObject().put("type", "MINIAPPLET_BATCH")
            .put("batchPreSignerUrl", base + "presign/" + operation)
            .put("batchPostSignerUrl", base + "postsign/" + operation)
            .put("documentos", JSONArray().put(entry))
    }

    private fun syntheticId(random: Random) =
        "123e4567-e89b-42d3-a456-" + random.nextLong(1_000_000_000).toString().padStart(12, '0')

    private companion object {
        val ID: UUID = UUID.fromString("123e4567-e89b-42d3-a456-426614174060")
    }
}
