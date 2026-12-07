package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpainRegionalSigningAdaptersPropertyTest {
    private val clock = Clock.fixed(goldenInstant, ZoneOffset.UTC)
    private val identity by lazy { syntheticIdentity() }

    @Test
    fun onlyRegisteredTuplesCanReachCertificateSelection() = runTest {
        val random = Random(0x17A71)
        val cases = regionalCases()
        assertEquals(17, cases.map { it.adapter.id }.distinct().size)
        for (case in cases) {
            val positive = ChainProbe()
            request(case).use { case.adapter.prepare(it, positive) }
            assertTrue("fixture must reach the chain guard: ${case.name}", positive.read)
            for (field in listOf("origin", "algorithm", "format").shuffled(random)) {
                val probe = ChainProbe()
                val algorithm = SigningAlgorithm.entries.filterNot { it == case.algorithm }.random(random)
                val format = SigningFormat.entries.filterNot { it == case.format }.random(random)
                val other = case.copy(
                    host = if (field == "origin") "other-${random.nextInt(10_000)}.example" else case.host,
                    algorithm = if (field == "algorithm") algorithm else case.algorithm,
                    format = if (field == "format") format else case.format,
                )
                request(other).use {
                    assertEquals(ProtocolPrepareResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL),
                        case.adapter.prepare(it, probe))
                }
                assertFalse("${case.name} read the chain for wrong $field", probe.read)
            }
        }
    }

    @Test
    fun canariasAcceptsRealUtcDatesIncludingLeapDaysButNotImpossibleCalendarValues() {
        val formatter = DateTimeFormatter.ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC)
        val random = Random(0xCA1A)
        repeat(96) {
            val date = goldenInstant.plusSeconds(random.nextLong(-1_000_000_000, 1_000_000_000))
            val text = formatter.format(date)
            assertTrue(CanariasCertificateLoginCadesAdapter.isExactChallenge(text.encodeToByteArray()))
            val wrongWeekday = formatter.format(date.plusSeconds(86_400)).take(3) + text.drop(3)
            assertFalse(CanariasCertificateLoginCadesAdapter.isExactChallenge(wrongWeekday.encodeToByteArray()))
        }
        val leapDay = "Thu, 29 Feb 2024 00:00:00 GMT".encodeToByteArray()
        assertTrue(CanariasCertificateLoginCadesAdapter.isExactChallenge(leapDay))
        for (invalid in listOf("Sat, 31 Apr 2027 18:02:01 GMT", "Wed, 02 Jan 2030 25:00:00 GMT")) {
            assertFalse(CanariasCertificateLoginCadesAdapter.isExactChallenge(invalid.encodeToByteArray()))
        }
    }

    @Test
    fun eivissaChecksBothPartsOfAnOptionalMediaType() = runTest {
        val case = regionalCases().single { it.name == "Eivissa" }
        val certificate = Base64.getEncoder().encodeToString(identity.certificate.encoded)
        val properties = "headless=true\nfilter=encodedcert:$certificate;filter=nonexpired:\nmode=implicit\n"
        for (mime in listOf("application/pdf", "application/vnd.etsi.asic-e+zip", "text/xml")) {
            request(case, properties = "${properties}mimeType=$mime\n").use {
                (case.adapter.prepare(it, identity.chain) as ProtocolPrepareResult.Success).preSign.close()
            }
        }
        val random = Random(0xE171)
        repeat(20) {
            val word = "application${random.nextInt(100)}"
            for (incomplete in listOf(word, "$word/", "$word/pdf/xml", "$word//pdf")) {
                request(case, properties = "${properties}mimeType=$incomplete\n").use {
                    assertEquals(ProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED),
                        case.adapter.prepare(it, identity.chain))
                }
            }
        }
    }

    @Test
    fun accedaAllowsTheBoundedSignatureGapInAdditionToTheCmsCoveredBytes() = runTest {
        val case = regionalCases().single { it.name == "ACCEDA" }
        val random = Random(0xACCEDA)
        for (padding in listOf(512_000, random.nextInt(513_000, 515_000))) {
            val original = document(padding)
            request(case, data = original, properties = AccedaPadesAdapter.EXPECTED_EXTRA_PROPERTIES).use { owner ->
                val preparation = case.adapter.prepare(owner, identity.chain) as ProtocolPrepareResult.Success
                preparation.preSign.use { prepared ->
                    val local = prepared.withBytesToSign {
                        JcaLocalSignatureEngine().sign(it, identity, case.algorithm)
                    }
                    (local as LocalSignatureResult.Success).signature.use { signature ->
                        val result = case.adapter.complete(owner, prepared, signature)
                        (result as ProtocolCompletionResult.Success).signature.use { output ->
                            output.withBytes {
                                assertTrue(it.size > AccedaPadesAdapter.MAX_PDF_BYTES)
                                assertArrayEquals(original, it.copyOfRange(0, original.size))
                                assertTrue(PadesDetachedCodec.validate(it))
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun pageTreeSelectionFollowsOnlyTheFirstChildAndTerminatesOnInconsistentLinks() {
        val random = Random(0xB0A7)
        repeat(40) {
            val depth = random.nextInt(1, 25)
            val ids = (1..(depth + 1)).shuffled(random)
            val nodes = ids.zipWithNext().associate { (parent, child) ->
                parent to "/Type /Pages /Kids [ $child 0 R ] /Count 1"
            }.toMutableMap()
            nodes[ids.last()] = "/Type /Page /MediaBox [0 0 612 792]"
            assertEquals(ids.last(), PadesDetachedCodec.resolveFirstPage(ids.first(), nodes))
            nodes[ids.last()] = "/Type /Pages /Kids [ ${ids.first()} 0 R ] /Count 1"
            assertThrows(IllegalStateException::class.java) {
                PadesDetachedCodec.resolveFirstPage(ids.first(), nodes)
            }
        }
    }

    @Test
    fun accedaRejectsChangedDescriptionBeforeReadingTheCertificateChain() = runTest {
        val case = regionalCases().single { it.name == "ACCEDA" }.copy(description = "Otro trámite")
        val probe = ChainProbe()
        request(case).use {
            assertEquals(ProtocolPrepareResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL),
                case.adapter.prepare(it, probe))
        }
        assertFalse(probe.read)
    }

    private fun regionalCases() = adapterGoldenCases().filterNot { it.name in setOf("Aragon", "UGR", "Tenerife") } +
        listOf(
            AdapterGoldenCase("ACCEDA", AccedaPadesAdapter(clock), AccedaPadesAdapter.PROFILE_ID,
                "sede.administracionespublicas.gob.es", SigningAlgorithm.SHA1_WITH_RSA,
                AccedaPadesAdapter.SAFE_DESCRIPTION, byteArrayOf(), format = SigningFormat.PADES),
            AdapterGoldenCase("Fuerteventura", FuerteventuraPadesAdapter(clock), FuerteventuraPadesAdapter.PROFILE_ID,
                "sede.cabildofuer.es", SigningAlgorithm.SHA256_WITH_RSA, FuerteventuraPadesAdapter.SAFE_DESCRIPTION,
                byteArrayOf(), page = FuerteventuraPadesAdapter.SIGNING_PAGE_URL, format = SigningFormat.PADES),
            AdapterGoldenCase("Gran Canaria", GranCanariaPadesAdapter(clock), GranCanariaPadesAdapter.PROFILE_ID,
                "sede.grancanaria.com", SigningAlgorithm.SHA512_WITH_RSA, GranCanariaPadesAdapter.SAFE_DESCRIPTION,
                byteArrayOf(), page = GranCanariaPadesAdapter.SIGNING_PAGE_URL, format = SigningFormat.PADES),
            AdapterGoldenCase("MINECO", MinecoPadesAdapter(clock), MinecoPadesAdapter.PROFILE_ID,
                "serviciosede.mineco.gob.es", SigningAlgorithm.SHA512_WITH_RSA, MinecoPadesAdapter.SAFE_DESCRIPTION,
                byteArrayOf(), page = MinecoPadesAdapter.SIGNING_PAGE_URL, format = SigningFormat.PADES),
            AdapterGoldenCase("Policia", PoliciaXadesDetachedAdapter(clock), PoliciaXadesDetachedAdapter.PROFILE_ID,
                "sede.policia.gob.es", SigningAlgorithm.SHA1_WITH_RSA, PoliciaXadesDetachedAdapter.SAFE_DESCRIPTION,
                byteArrayOf(), format = SigningFormat.XADES),
            AdapterGoldenCase("AEMET", AemetCertificateLoginCadesAdapter(clock),
                AemetCertificateLoginCadesAdapter.PROFILE_ID, "sede.aemet.gob.es", SigningAlgorithm.SHA1_WITH_RSA,
                AemetCertificateLoginCadesAdapter.SAFE_DESCRIPTION,
                "123".encodeToByteArray(), page = AemetCertificateLoginCadesAdapter.SIGNING_PAGE_URL),
        )

    private val versionTwoCases = setOf("AIReF", "Canarias", "AEMET", "MINECO", "Fuerteventura", "Policia")

    private fun request(
        case: AdapterGoldenCase,
        data: ByteArray = case.data,
        properties: String = case.properties,
    ) = NormalizedSignRequest(
        requestId = UUID(0, 7), protocolId = case.adapter.id,
        context = SigningContext(
            profileId = case.profile,
            profileVersion = if (case.name in versionTwoCases) 2 else 1,
            origin = TrustedOrigin("https", case.host, 443), navigationId = NavigationId("regional-test"),
            observedAt = goldenInstant, pageUrl = case.page,
        ),
        algorithm = case.algorithm, format = case.format, safeDescription = case.description,
        payload = MiniAppletPayloadCodec.encode(data, properties),
    )

    private fun document(padding: Int): ByteArray = buildString {
        append("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf("/Type /Catalog /Pages 2 0 R", "/Type /Pages /Kids [3 0 R] /Count 1",
            "/Type /Page /Parent 2 0 R /MediaBox [0 0 612 792]")
        for ((i, body) in objects.withIndex()) {
            offsets += length
            append("${i + 1} 0 obj\n<< $body >>\nendobj\n")
        }
        repeat(padding) { append(' ') }
        append('\n')
        val xref = length
        append("xref\n0 4\n0000000000 65535 f \n")
        offsets.forEach { append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
        append("trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    }.encodeToByteArray()

    private class ChainProbe : AbstractList<X509Certificate>() {
        var read = false
        override val size: Int get() { read = true; return 0 }
        override fun get(index: Int): X509Certificate = error("No certificates in the probe")
    }
}
