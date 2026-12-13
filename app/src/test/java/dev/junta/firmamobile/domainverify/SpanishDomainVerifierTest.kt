package dev.junta.firmamobile.domainverify

import dev.junta.firmamobile.domainverify.SpanishDomainCheck.Listed
import dev.junta.firmamobile.domainverify.SpanishDomainCheck.Unverified
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SpanishDomainVerifierTest {
    @Test
    fun exactNationalServicesKeepTheirIdentityNotPathsOrFormParameters() {
        val national = mapOf(
            "sede.agenciatributaria.gob.es" to SpanishPortal.AEAT,
            "www.sede.fnmt.gob.es" to SpanishPortal.FNMT,
            "www.fnmt.es" to SpanishPortal.FNMT,
            "sede.seg-social.gob.es" to SpanishPortal.SOCIAL_SECURITY,
            "portal.seg-social.gob.es" to SpanishPortal.SOCIAL_SECURITY,
            "prestaciones.seg-social.es" to SpanishPortal.SOCIAL_SECURITY,
            "sede.dgt.gob.es" to SpanishPortal.DGT,
            "sede.sepe.gob.es" to SpanishPortal.SEPE,
            "clave.gob.es" to SpanishPortal.CLAVE,
        )
        for ((host, directory) in national) {
            val result = SpanishDomainVerifier.inspect("HTTPS://${host.uppercase()}:443/acción?id=PRIVADO#paso")
            assertEquals(Listed(host, directory), result)
            assertEquals("ES", directory.regionCode)
            assertTrue("PRIVADO" !in result.toString())
        }
    }

    @Test
    fun authenticationGatewaysMatchOnlyTheirExactHostsRegardlessOfDeviceLocale() {
        assertEquals(
            Listed("pasarela.clave.gob.es", SpanishPortal.CLAVE),
            SpanishDomainVerifier.inspect("https://PASARELA.CLAVE.GOB.ES/Proxy2/ServiceProvider"),
        )
        assertEquals(
            Listed("www2.agenciatributaria.gob.es", SpanishPortal.AEAT),
            SpanishDomainVerifier.inspect("HTTPS://WWW2.AGENCIATRIBUTARIA.GOB.ES:443/"),
        )
        val neighbours = listOf(
            "agenciatributaria.gob.es",
            "example.agenciatributaria.gob.es",
            "example.www2.agenciatributaria.gob.es",
            "example.clave.gob.es",
            "example.pasarela.clave.gob.es",
        )
        neighbours.forEach { assertEquals(Unverified.UNLISTED_GOB_ES, SpanishDomainVerifier.inspect("https://$it")) }
    }

    @Test
    fun internationalHostWarningNeverMasksInvalidNavigation() {
        val malformed = listOf(
            "bü\u202Echer.example/",
            "bücher.example:0443/",
            "bücher.example:65536/",
            "bücher.example:/",
            "xn--bcher-kva.example:bad/",
            "xn--bcher-kva.example/\u2066",
            "bücher.example/%GG",
        )
        malformed.forEach { assertEquals(Unverified.AMBIGUOUS_ADDRESS, SpanishDomainVerifier.inspect("https://$it")) }
    }

    @Test
    fun seededPortPolicyPrecedesInternationalHostWarningsForBothSpellings() {
        val random = Random(211_026)
        for (host in listOf("bücher.example", "xn--bcher-kva.example")) {
            val prefix = "https://$host"
            assertEquals(Unverified.INTERNATIONALIZED_HOST, SpanishDomainVerifier.inspect("$prefix/"))
            assertEquals(Unverified.INTERNATIONALIZED_HOST, SpanishDomainVerifier.inspect("$prefix:443/"))
            repeat(128) {
                val port = random.nextInt(444, 65_536)
                assertEquals(Unverified.NON_STANDARD_PORT, SpanishDomainVerifier.inspect("$prefix:$port/"))
                assertEquals(Unverified.AMBIGUOUS_ADDRESS, SpanishDomainVerifier.inspect("$prefix:0$port/"))
            }
        }
    }

    @Test
    fun coversAllSeventeenRegionalCatalogsAndBothAutonomousCities() {
        val entries = mapOf(
            "ES-AN" to "veaja.cloud.juntadeandalucia.es",
            "ES-AR" to "aplicaciones.aragon.es",
            "ES-AS" to "miprincipado.asturias.es",
            "ES-IB" to "apps.caib.es",
            "ES-CN" to "sede.gobiernodecanarias.org",
            "ES-CB" to "rec.cantabria.es",
            "ES-CL" to "presidencia.jcyl.es",
            "ES-CM" to "registrounicociudadanos.jccm.es",
            "ES-CT" to "tramits.gencat.cat",
            "ES-VC" to "www.tramita.gva.es",
            "ES-EX" to "tramites.juntaex.es",
            "ES-GA" to "sede.xunta.gal",
            "ES-MD" to "gestiona2.comunidad.madrid",
            "ES-MC" to "sede.carm.es",
            "ES-NC" to "www.navarra.es",
            "ES-PV" to "www.euskadi.eus",
            "ES-RI" to "ias1.larioja.org",
            "ES-CE" to "sede.ceuta.es",
            "ES-ML" to "sede.melilla.es",
        )
        for ((code, host) in entries) {
            val listed = SpanishDomainVerifier.inspect("https://$host/trámites") as Listed
            assertEquals(host, listed.host)
            assertEquals(code, listed.portal.regionCode)
        }
    }

    @Test
    fun classifiesOnlyExactDestinationsAndSeparatesNamespaceFromDirectory() {
        assertEquals(Unverified.UNLISTED_GOB_ES, SpanishDomainVerifier.inspect("https://example.gob.es/"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://gob.es/"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://web.example/clave.gob.es"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://web.example/?q=sede.dgt.gob.es"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://web.example/#www.fnmt.es"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://web.example/?q=.gob.es"))
    }

    @Test
    fun noImplicitHttpsOrRepairOfNavigationOrigins() {
        assertEquals(Unverified.HTTP_DOWNGRADE, SpanishDomainVerifier.inspect("hTtP://sede.dgt.gob.es/"))
        assertEquals(Unverified.NOT_HTTPS, SpanishDomainVerifier.inspect("//sede.dgt.gob.es"))
        assertEquals(Unverified.NOT_HTTPS, SpanishDomainVerifier.inspect("sede.dgt.gob.es"))
        assertEquals(Unverified.NON_STANDARD_PORT, SpanishDomainVerifier.inspect("https://sede.dgt.gob.es:444/"))
        val malformed = listOf(
            "https://sede.dgt.gob.es./",
            "https://sede.dgt.gob.es.:443",
            "https://sede.dgt.gob.es..",
            "https://sede.dgt.gob.es:0443/",
            "https://sede.dgt.gob.es:/",
            "https://web.example/\u0000",
            "https://web.example/\u202E",
            "https://user@web.example/",
            "https://%65xample.org",
            "https:///path",
            "https://[::1]",
            "https://127.0.0.1",
            "https://web.example/%GG",
            "https://web.example/\\",
            "https://web.example/\uD800",
        )
        malformed.forEach { assertEquals(Unverified.AMBIGUOUS_ADDRESS, SpanishDomainVerifier.inspect(it)) }
    }

    @Test
    fun unicodeOrEncodedInternationalHostRequiresReviewButLocalizedPathIsAllowed() {
        val hosts = listOf("bücher.example", "xn--bcher-kva.example", "abc.XN--BCHER-KVA.example", "éxample.gal")
        for (host in hosts) {
            val result = SpanishDomainVerifier.inspect("https://$host:443/path")
            assertEquals(Unverified.INTERNATIONALIZED_HOST, result)
            assertTrue(host !in result.toString())
        }
        val local = "https://www.euskadi.eus/egoitza/ziurtagiria?q=mañana#xn--bcher-kva"
        assertEquals(Listed("www.euskadi.eus", SpanishPortal.BASQUE_COUNTRY), SpanishDomainVerifier.inspect(local))
    }

    @Test
    fun browserLengthLimitIsInclusiveAndAppliesToTheWholeInput() {
        val exact = "https://www.sede.fnmt.gob.es/".padEnd(8_192, 'a')
        assertEquals(Listed("www.sede.fnmt.gob.es", SpanishPortal.FNMT), SpanishDomainVerifier.inspect(exact))
        assertEquals(Unverified.AMBIGUOUS_ADDRESS, SpanishDomainVerifier.inspect(exact + "b"))
    }

    @Test
    fun seededCasePortAndTransportNeverInheritThePreviousMatch() {
        val random = Random(21_122_026)
        val canonical = "sede.agenciatributaria.gob.es"
        repeat(1_024) {
            val host = canonical.map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val port = if (random.nextBoolean()) "" else ":443"
            val suffix = "/trámite/${random.nextInt(999)}?lang=ca#resum"
            val expected = Listed(canonical, SpanishPortal.AEAT)
            assertEquals(expected, SpanishDomainVerifier.inspect("https://$host$port$suffix"))
            assertEquals(Unverified.HTTP_DOWNGRADE, SpanishDomainVerifier.inspect("http://$host$port$suffix"))
            val unknown = "https://r${random.nextInt(999)}.example/$host"
            assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect(unknown))
        }
    }

    @Test
    fun listingsDoNotGrantAnEntireFamilyOfHosts() {
        // Reserved test labels; the directory is deliberately exact, even within the government namespace.
        assertEquals(
            Unverified.UNLISTED_GOB_ES,
            SpanishDomainVerifier.inspect("https://example.sede.dgt.gob.es/"),
        )
        assertEquals(
            Unverified.UNKNOWN_HOST,
            SpanishDomainVerifier.inspect("https://example.sede.xunta.gal/"),
        )
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://gob.es.example/"))
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://sede.example/"))
    }

    @Test
    fun aRegionalMatchCarriesNoAuthorityOverAnotherStopInTheSameFlow() {
        val hops = listOf(
            "https://www.juntadeandalucia.es/",
            "https://clave.gob.es/",
            "https://sede.administracion.gob.es/",
            "https://reg.redsara.es/es/",
        )
        val expected = listOf(
            SpanishPortal.ANDALUSIA,
            SpanishPortal.CLAVE,
            SpanishPortal.GENERAL_ACCESS,
            SpanishPortal.REGISTRY,
        )
        assertEquals(expected, hops.map { (SpanishDomainVerifier.inspect(it) as Listed).portal })
        assertEquals(Unverified.UNKNOWN_HOST, SpanishDomainVerifier.inspect("https://other.example/"))
    }

    @Test
    fun seededLabelsRespectDnsBoundariesAndDoNotResolveUnlistedGovernmentHosts() {
        val random = Random(21_789)
        repeat(1_024) {
            val length = random.nextInt(1, 70)
            val label = "a".repeat(length)
            val expected = if (length <= 63) Unverified.UNLISTED_GOB_ES else Unverified.AMBIGUOUS_ADDRESS
            assertEquals(expected, SpanishDomainVerifier.inspect("https://$label.gob.es:443/"))
        }
    }
}
