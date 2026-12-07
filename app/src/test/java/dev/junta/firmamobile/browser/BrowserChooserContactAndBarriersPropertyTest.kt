package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserChooserContactAndBarriersPropertyTest {
    private val random = Random(26070603)

    @Test fun pickerHintsAreBoundedAndNeverHideSignatureFilesWithAnUnknownProviderType() {
        val cms = "application/pkcs7-signature"
        assertEquals(listOf("application/pdf", cms), UploadAcceptTypes.resolve(arrayOf(".pdf,$cms")))
        assertTrue(UploadAcceptTypes.resolve(arrayOf(".pdf,".repeat(900))).isEmpty())
        assertTrue(UploadAcceptTypes.resolve(Array(65) { ".pdf" }).isEmpty())
        repeat(150) {
            val receipt = listOf(".xSiG", ".cSiG").random(random)
            val selected = listOf("application/xml", cms, receipt, ".PDF").shuffled(random)
            assertTrue(UploadAcceptTypes.resolve(arrayOf(selected.joinToString(","))).isEmpty())
        }
    }

    @Test fun anUnavailablePickerHasNoOutstandingResult() {
        var calls = 0
        repeat(75) {
            val available = random.nextBoolean()
            assertEquals(available, dispatchBrowserFilePicker {
                calls++
                check(available) { "synthetic launcher teardown" }
            })
        }
        assertEquals(75, calls)
    }

    @Test fun spanishContactSubjectIsOneHeaderRegardlessOfCapitalization() {
        val address = "soporte@sede.example"
        val subject = "%C2%BFCita%20para%20ma%C3%B1ana%3F"
        val canonical = "mailto:$address?subject=$subject"
        repeat(120) {
            val header = "subject".map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val contact = checkNotNull(ContactLinkPolicy.parse("mailto:$address?$header=$subject"))
            assertEquals("¿Cita para mañana?", contact.subject)
            assertEquals(canonical, contact.uri)
            val forbidden = listOf("%0A", "%0D", "%E2%80%AE", "&body=extra").random(random)
            assertNull(ContactLinkPolicy.parse("mailto:$address?$header=Aviso$forbidden"))
            val localNumber = random.nextInt(600_000_000, 700_000_000).toString()
            assertEquals("+34$localNumber", ContactLinkPolicy.parse("tel:+34-" + localNumber)?.destination)
        }
    }

    @Test fun barrierRequiresItsOwnTokenEvenAcrossIndependentOwnersAtTheSameGeneration() {
        repeat(150) {
            val a = ClientCertPreferenceBarrier<Int> { 10L }
            val b = ClientCertPreferenceBarrier<Int> { 10L }
            val value = random.nextInt()
            val own = a.beginClear(value)
            val foreign = b.beginClear(value)
            assertFalse(a.complete(foreign))
            assertFalse(a.complete(ClientCertPreferenceBarrierToken(own.generation)))
            assertTrue(a.complete(own))
            assertNull(a.consumeReady(foreign))
            assertEquals(value, a.consumeReady(own))
            assertNull(a.consumeReady(own))
        }
    }

    @Test fun barrierRejectsClockRollbackAndDoesNotTruncateAValidNearLimitWindow() {
        repeat(150) {
            val start = random.nextLong(1_000L, 10_000L)
            var now = start
            val barrier = ClientCertPreferenceBarrier<Int> { now }
            val token = barrier.beginClear(1)
            now -= random.nextLong(1L, 1_000L)
            assertFalse(barrier.complete(token))
            assertTrue(barrier.consumeFailure(token))
            now = Long.MAX_VALUE - random.nextLong(1L, 100L)
            val nearLimit = barrier.beginClear(2)
            now = Long.MAX_VALUE
            assertTrue(barrier.complete(nearLimit))
            assertEquals(2, barrier.consumeReady(nearLimit))
        }
    }

    @Test fun invalidEpochsCannotOwnAPopupOrVerifiedSigningFrame() {
        val owner = Any()
        val lease = PopupOwnerLease<Any>({ view, _ -> view === owner }, { 1L })
        val page = "https://sede.example"
        (listOf(Long.MIN_VALUE, -1L, Long.MAX_VALUE) + List(100) { random.nextLong(-1000L, 0L) }).forEach { epoch ->
            val doc = AfirmaFrameDocument(page, epoch, "a".repeat(32))
            assertNull(lease.reserve(owner, epoch))
            assertFalse(VerifiedAfirmaFrameSource.permitsSource(page, true, doc))
            assertFalse(VerifiedAfirmaFrameSource.isCurrent(doc, doc))
        }
    }

    @Test fun invalidEpochsCannotArmRegionalClientCertificateNavigation() {
        val registry = BuiltInSiteProfiles.qaRegistry
        val gate = ClientAuthNavigationAuthorizer(registry) { 0L }
        val profile = ProfileId("dgoj-public-navigation")
        val source = "https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"
        val target = "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen"
        repeat(100) {
            val epoch = random.nextLong(-10_000L, 0L)
            assertNull(gate.observeTopLevelResourceRequest(profile, source, target, "POST", epoch, true))
        }
        assertEquals(profile, gate.observeTopLevelResourceRequest(profile, source, target, "POST", 0L, true)?.profileId)
    }

    @Test fun bothFrameEnvelopeFormatsKeepTheirExactOpaqueUri() {
        val documentId = "c".repeat(32)
        repeat(150) {
            val uri = "afirma://sign?fileid=" + random.nextInt(1, 100_000)
            val id = random.nextInt().toUInt().toString(16).padStart(8, '0')
            assertEquals(AfirmaFrameMessage(documentId, uri),
                VerifiedAfirmaFrameSource.parseMessage("$documentId\n$uri"))
            assertEquals(AfirmaFrameMessage(documentId, uri, id),
                VerifiedAfirmaFrameSource.parseMessage("$documentId\n$id\n$uri"))
            assertNull(VerifiedAfirmaFrameSource.parseMessage("$documentId\n$id!\n$uri"))
        }
    }
}
