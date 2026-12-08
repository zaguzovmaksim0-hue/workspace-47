package dev.junta.firmamobile.ui

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.profile.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
class BrowserUrlSanitizerTest {
    @Test
    fun queryFragmentAndEphemeralCanariesNeverReachDisplayedUrl() {
        val sanitized = safeBrowserDisplayUrl(
            "https://ws235.juntadeandalucia.es/authenticationFacade" +
                "?ticketId=ephemeral-canary&webSessionId=session-canary#fragment-canary",
        )

        assertEquals("https://ws235.juntadeandalucia.es/authenticationFacade", sanitized)
        assertFalse(sanitized.contains("canary"))
    }

    @Test
    fun unsafeOrMalformedValuesCollapseToAnOriginlessHttpsPlaceholder() {
        listOf(
            "javascript:alert(1)",
            "https://",
            "not a url",
        ).forEach { raw -> assertEquals("https://", safeBrowserDisplayUrl(raw)) }
    }

    @Test
    fun dedicatedWebViewIsNeverExposedToTheSigningCoordinator() {
        val webView = WebView(ApplicationProvider.getApplicationContext<Context>())

        assertNull(browserWebViewForSigning(webView, dedicated = true))
        assertSame(webView, browserWebViewForSigning(webView, dedicated = false))
    }

    @Test
    fun exactClientTlsInitiatorRestoresItsProfileButRequestOriginDoesNot() {
        assertEquals(
            ProfileId("carne-joven-andalucia"),
            initiatorProfileForUrl(
                "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp",
            ),
        )
        assertNull(
            initiatorProfileForUrl("https://ws235.juntadeandalucia.es/authenticationFacade"),
        )
    }

    @Test
    fun selectedProfileContourRemainsProfileScopedWhenTwoProfilesShareTransportesOrigin() {
        val sepes = ProfileId("sepes-transportes-public-complaints")
        val transportes = ProfileId("transportes-qys-cert-login")
        val sepesPage = "https://sede.transportes.gob.es/grupo-transportes/entidad-publica-empresarial-suelo-sepes/quejas-reclamaciones"
        val signingPage = "https://sede.transportes.gob.es/MFOM.genericprocedure.web/Autenticacion.aspx"

        assertTrue(urlBelongsToSelectedProfile(sepesPage, sepes))
        assertTrue(urlBelongsToSelectedProfile(signingPage, transportes))
        assertTrue(urlBelongsToSelectedProfile(signingPage, sepes))
    }

    @Test
    fun selectedProfileContourNeverAdoptsAnotherImplementedOrigin() {
        val junta = ProfileId("junta-andalucia")

        assertTrue(
            urlBelongsToSelectedProfile(
                "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/",
                junta,
            ),
        )
        assertTrue(
            urlBelongsToSelectedProfile("https://ssoweb.juntadeandalucia.es/redirect", junta),
        )
        assertFalse(urlBelongsToSelectedProfile("https://reg.redsara.es/es/", junta))
        assertFalse(urlBelongsToSelectedProfile("https://unknown.example/", junta))
    }

    @Test
    fun nonDefaultHttpsPortsAndIdnHostsPreserveDisplayIdentityWithoutLeakingQueries() {
        val toledo = safeBrowserDisplayUrl("https://sede.toledo.es:843/tramite?ticket=secret-canary#frag")
        assertEquals("https://sede.toledo.es:843/tramite", toledo)
        assertEquals("toledo.es · sede.toledo.es", BrowserAddressPresentation.hostOf(toledo, "unavailable"))

        val idn = safeBrowserDisplayUrl("https://bücher.example:8443/login?token=canary#top")
        assertEquals("https://xn--bcher-kva.example:8443/login", idn)
        assertEquals("xn--bcher-kva.example", BrowserAddressPresentation.hostOf(idn, "unavailable"))

        val random = kotlin.random.Random(202612083)
        repeat(48) {
            val port = 1 + random.nextInt(65_535)
            val host = "portal${random.nextInt(10_000)}.redsara.es"
            val secret = "tok-${random.nextInt(999_999)}"
            val sanitized = safeBrowserDisplayUrl("https://$host:$port/app/step?SAML=$secret#frag-$secret")
            assertFalse(sanitized.contains(secret))
            assertTrue(sanitized.startsWith("https://$host:$port/app/step"))
            assertEquals("redsara.es · $host", BrowserAddressPresentation.hostOf(sanitized, "unavailable"))
            assertEquals("https://", safeBrowserDisplayUrl("https://user@$host:$port/app"))
            assertEquals("https://", safeBrowserDisplayUrl("http://$host:$port/app"))
            assertEquals("https://", safeBrowserDisplayUrl("https://localhost:$port/app"))
        }
    }
}
