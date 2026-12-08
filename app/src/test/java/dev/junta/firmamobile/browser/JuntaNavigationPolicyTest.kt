package dev.junta.firmamobile.browser

import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class JuntaNavigationPolicyTest {
    private val policy = JuntaNavigationPolicy(ProfileId("junta-andalucia"))
    private val trustedPage =
        "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/ovorion/"

    @Test
    fun keepsSelectedProfileHttpsNavigationInsideWebView() {
        val decision = policy.decide(
            "https://ssoweb.juntadeandalucia.es/login?continue=1",
            trustedPage,
        )

        assertEquals(NavigationDecision.AllowInWebView, decision)
    }

    @Test
    fun allowsCrossProfileBrowsingWithoutRebindingTheSecurityProfile() {
        val decision = policy.decide("https://reg.redsara.es/es/", trustedPage)

        assertEquals(NavigationDecision.AllowInWebView, decision)
    }

    @Test
    fun allowsThirdPartyHttpsButBlocksHttpDowngrades() {
        val https = policy.decide("https://example.org/help", trustedPage)
        assertEquals(NavigationDecision.AllowInWebView, https)

        val http = policy.decide("http://example.org/help", trustedPage)
            as NavigationDecision.Block
        assertEquals(NavigationBlockReason.INSECURE_HTTP, http.reason)
    }

    @Test
    fun publicHttpNavigationOffersHttpsWithoutAnInsecureProbe() {
        val publicPolicy = JuntaNavigationPolicy(null)
        val addresses = mapOf(
            "http://public.example/form?q=%2f%2F+a#section" to
                "https://public.example/form?q=%2f%2F+a#section",
            "HTTP://Public.Example:80/form?state=one#done" to
                "https://Public.Example/form?state=one#done",
            "http://public.example:8443/" to "https://public.example:8443/",
            "http://public.example:4443/" to "https://public.example:4443/",
        )
        addresses.forEach { (http, https) ->
            val decision = publicPolicy.decide(http, null) as NavigationDecision.UpgradeToHttps
            assertEquals(https, decision.uri.toString())
        }
    }

    @Test
    fun publicHttpUpgradeRejectsUnsafeOrAmbiguousAddresses() {
        val publicPolicy = JuntaNavigationPolicy(null)
        listOf(
            "http://localhost/",
            "http://service.local:8443/",
            "http://127.0.0.1/",
            "http://192.0.2.1:4443/",
            "http://[::1]/",
            "http://user@public.example/",
            "http://%70ublic.example/",
            "http://public.example:/",
            "http://public.example:080/",
            "http://public.example:0/",
            "http://public.example:65536/",
            "http://public.example/%GG",
            "http://public.example/a\\b",
            "http://public.example/" + "a".repeat(8192),
        ).forEach { target ->
            assertEquals(target, NavigationDecision.Block(NavigationBlockReason.INSECURE_HTTP),
                publicPolicy.decide(target, null))
        }
    }

    @Test
    fun nonDefaultPublicPortsUseUniversalDispatchWithoutProfileSigningAuthority() {
        val publicPolicy = JuntaNavigationPolicy(null)
        val request = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=c3ludGhldGlj"
        for (port in listOf(8443, 4443)) {
            val page = "https://www.juntadeandalucia.es:$port/"
            assertEquals(NavigationDecision.AllowInWebView, publicPolicy.decide(page, null))
            // Universal requests stay on the native consent path, never HandleAfirma.
            assertEquals(NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_SCHEME),
                publicPolicy.decide(request, page))
            assertEquals(NavigationDecision.Block(NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN),
                policy.decide(request, page))
        }
    }

    @Test
    fun universalRetrievalOriginRetainsTheActualPublicPort() {
        val publicPolicy = JuntaNavigationPolicy(null)
        val request = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&fileid=synthetic"
        for (port in listOf(8443, 4443)) {
            val page = "https://public.example:$port/form"
            val sameOrigin = Uri.encode("https://public.example:$port/retrieve")
            val differentOrigin = Uri.encode("https://public.example/retrieve")
            assertEquals(NavigationDecision.Block(NavigationBlockReason.UNSUPPORTED_SCHEME),
                publicPolicy.decide("$request&rtservlet=$sameOrigin", page))
            assertEquals(NavigationDecision.Block(NavigationBlockReason.INVALID_AFIRMA_URI),
                publicPolicy.decide("$request&rtservlet=$differentOrigin", page))
        }
    }

    @Test
    fun upgradesOnlyExactOfvirtualLegacyHttpDowngradeToHttps() {
        val ofvirtualPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual"))
        val current = "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
        val target = "http://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn?state=ok#done"

        val decision = ofvirtualPolicy.decide(target, current) as NavigationDecision.UpgradeToHttps

        assertEquals(
            "https://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn?state=ok#done",
            decision.uri.toString(),
        )
    }

    @Test
    fun rejectsEveryOtherHttpNavigationIncludingNearMisses() {
        val ofvirtualPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual"))
        val current = "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
        val blockedTargets = listOf(
            "http://ws072.juntadeandalucia.es/outside/legacyReturn",
            "http://user@ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn",
            "http://ws072.juntadeandalucia.es:8080/ofvirtual/auth/legacyReturn",
            "http://ws072.juntadeandalucia.es.evil.example/ofvirtual/auth/legacyReturn",
            "http://example.org/ofvirtual/auth/legacyReturn",
        )

        blockedTargets.forEach { target ->
            val decision = ofvirtualPolicy.decide(target, current) as NavigationDecision.Block
            assertEquals(target, NavigationBlockReason.INSECURE_HTTP, decision.reason)
        }
        val untrustedCurrent = ofvirtualPolicy.decide(
            "http://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn",
            "https://evil.example/ofvirtual/auth/signInAutcertjs",
        ) as NavigationDecision.Block
        assertEquals(NavigationBlockReason.INSECURE_HTTP, untrustedCurrent.reason)
    }

    @Test
    fun interceptsAfirmaOnlyFromTheSelectedProfilesSigningOrigin() {
        val raw = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc"
        val accepted = policy.decide(raw, trustedPage) as NavigationDecision.HandleAfirma
        assertEquals(AfirmaOperation.SIGN, accepted.request.operation)

        listOf(
            "https://evil.example/",
            "https://reg.redsara.es/es/",
            "https://sede.juntadeandalucia.es/path",
        ).forEach { page ->
            val blocked = policy.decide(raw, page) as NavigationDecision.Block
            assertEquals(NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN, blocked.reason)
        }
    }

    @Test
    fun extractsEmbeddedAfirmaIntentBeforeConsideringExternalPackages() {
        val decision = policy.decide(
            "intent://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc" +
                "#Intent;scheme=afirma;package=es.gob.afirma;end",
            trustedPage,
        ) as NavigationDecision.HandleAfirma

        assertEquals(AfirmaOperation.SIGN, decision.request.operation)
    }

    @Test
    fun blocksAutoFirmaMarketAndGooglePlayFallbacks() {
        val urls = listOf(
            "market://details?id=es.gob.afirma",
            "https://play.google.com/store/apps/details?id=es.gob.afirma",
            "intent://details?id=es.gob.afirma" +
                "#Intent;scheme=market;package=com.android.vending;end",
            "intent://scan/#Intent;scheme=zxing;" +
                "S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore%2Fapps%2Fdetails%3Fid%3Des.gob.afirma;end",
        )

        urls.forEach { url ->
            val decision = policy.decide(url, trustedPage) as NavigationDecision.Block
            assertEquals(url, NavigationBlockReason.PLAY_STORE_FALLBACK, decision.reason)
        }
    }

    @Test
    fun directStoreNavigationMatchesDecodedTargetsRatherThanIncidentalText() {
        val universal = JuntaNavigationPolicy(null)
        val blocked = listOf(
            "https://play.google.com/store/apps/details?%69d=es.gob.%61firma",
            "https://market.android.com/details?referrer=package%3Des.gob.afirma",
            "https://play.google.com/store/search?q=%61utofirma",
        )
        val allowed = listOf(
            "https://play.google.com/store/apps/details?id=org.example.other&source=autofirma",
            "https://portal.example.org/?id=es.gob.afirma&topic=autofirma",
        )
        blocked.forEach {
            assertEquals(NavigationDecision.Block(NavigationBlockReason.PLAY_STORE_FALLBACK), universal.decide(it, trustedPage))
        }
        allowed.forEach { assertEquals(NavigationDecision.AllowInWebView, universal.decide(it, trustedPage)) }
    }

    @Test
    fun seededStorePolicyAgreesWithGenericFallbackAdmission() {
        val random = kotlin.random.Random(202612081)
        val universal = JuntaNavigationPolicy(null)
        repeat(100) {
            val host = if (random.nextBoolean()) "play.google.com" else "market.android.com"
            val target = if (random.nextBoolean()) "es.gob.afirma" else "es.gob.%61firma"
            val good = "https://$host/details?id=org.example.a${random.nextInt(10000)}&source=autofirma"
            val bad = "https://$host/details?referrer=id%3D" + URLEncoder.encode(target, "UTF-8")
            for ((url, blocked) in listOf(good to false, bad to true)) {
                val expected = if (blocked) NavigationDecision.Block(NavigationBlockReason.PLAY_STORE_FALLBACK)
                    else NavigationDecision.AllowInWebView
                assertEquals(expected, universal.decide(url, trustedPage))
                val intent = "intent://start#Intent;scheme=sampleauth;S.browser_fallback_url=" +
                    URLEncoder.encode(url, "UTF-8") + ";end"
                assertEquals(!blocked, universal.externalAppForConsent(intent, trustedPage) != null)
            }
        }
    }

    @Test
    fun failsClosedForUnknownSchemesAndUnvalidatedIntentTargets() {
        val unknown = policy.decide("javascript:alert(1)", trustedPage)
        assertEquals(
            NavigationBlockReason.UNSUPPORTED_SCHEME,
            (unknown as NavigationDecision.Block).reason,
        )

        val intent = policy.decide(
            "intent://pay#Intent;scheme=custom-pay;package=com.example.pay;end",
            trustedPage,
        )
        assertTrue(intent is NavigationDecision.Block)
        assertEquals(
            NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT,
            (intent as NavigationDecision.Block).reason,
        )
    }

    @Test
    fun clientAuthRequestOriginCanLoadButDoesNotGrantACertificate() {
        val carneJovenPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia"))
        val carneJovenPage = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"
        val ws235Target = "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert&appId=IAJ.CARNETJOVEN&ticketId=123&webSessionId=456&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"

        val decision = carneJovenPolicy.decide(ws235Target, carneJovenPage)
        assertEquals(NavigationDecision.AllowInWebView, decision)
    }

    @Test
    fun euskadiClientAuthPageCanLoadWithoutImplicitKeyPermission() {
        val euskadiPolicy = JuntaNavigationPolicy(ProfileId("euskadi-sede-electronica"))
        val source = "https://eidas.izenpe.com/trustedx-authserver/izenpe/authentication"
        val target = "https://eidas2.izenpe.com/cert-authn-external-validation/authenticate"

        assertEquals(NavigationDecision.AllowInWebView, euskadiPolicy.decide(target, source))
    }

    @Test
    fun veaBrowserNavigationIsIndependentFromCertificateGrant() {
        val vea = JuntaNavigationPolicy(
            ProfileId("junta-andalucia-vea-peg"),
            BuiltInSiteProfiles.qaRegistry,
        )
        val source = veaSource()
        val target = veaTarget()

        assertEquals(
            NavigationDecision.AllowInWebView,
            vea.decide(source, VEA_AUTH_FACADE),
        )
        assertEquals(
            NavigationDecision.AllowInWebView,
            vea.decide(target, source),
        )
        assertEquals(
            NavigationDecision.AllowInWebView,
            vea.decide("$VEA_API_RETURN?resCode=1", target),
        )
        assertEquals(
            NavigationDecision.AllowInWebView,
            vea.decide(VEA_API_END, "$VEA_API_RETURN?resCode=1"),
        )

        assertEquals(NavigationDecision.AllowInWebView, vea.decide(target, VEA_START))
    }

    @Test
    fun veaBrowserDoesNotRejectOrdinaryHttpsDueToQueryShape() {
        val vea = JuntaNavigationPolicy(
            ProfileId("junta-andalucia-vea-peg"),
            BuiltInSiteProfiles.qaRegistry,
        )
        val invalidSources = listOf(
            veaSource(redirect = "https://evil.example/?iniciarSolicitud=true&procedureId=1&versionId=2"),
            veaSource(redirect = "$VEA_START?iniciarSolicitud=false&procedureId=1&versionId=2"),
            veaSource(redirect = "$VEA_START?iniciarSolicitud=true&procedureId=1&versionId=2&extra=1"),
            veaSource().replace("modoAcceso=afirma", "modoAcceso=clave"),
        )
        invalidSources.forEach { source ->
            assertEquals(source, NavigationDecision.AllowInWebView, vea.decide(source, VEA_AUTH_FACADE))
        }
        listOf(
            "$VEA_API_RETURN?resCode=1&extra=1",
            "$VEA_API_END?extra=1",
            "https://api-veaja.cloud.juntadeandalucia.es/auth/other",
        ).forEach { target ->
            assertEquals(target, NavigationDecision.AllowInWebView, vea.decide(target, VEA_AUTH_FACADE))
        }
        listOf(
            veaTarget(appId = "IAJ.CARNETJOVEN"),
            veaTarget(callback = "https://evil.example/return"),
            veaTarget() + "&extra=1",
        ).forEach { target ->
            assertEquals(target, NavigationDecision.AllowInWebView, vea.decide(target, veaSource()))
        }
    }

    private fun veaSource(
        redirect: String = "$VEA_START?iniciarSolicitud=true&procedureId=123&versionId=456",
    ): String = "$VEA_API_LOGIN?modoAcceso=afirma" +
        "&comeBackUrl=${urlEncode(base64(VEA_AUTH_FACADE))}" +
        "&redirectUrl=${urlEncode(base64(redirect))}" +
        "&codigoProcedimiento=PEG_VEA"

    private fun veaTarget(
        appId: String = "CHIE.VEA",
        callback: String = VEA_API_RETURN,
    ): String = "https://ws235.juntadeandalucia.es/authenticationFacade" +
        "?action=validateCert&appId=$appId" +
        "&comeBackURL=${urlEncode(base64(callback))}" +
        "&ticketId=synthetic-ticket&webSessionId=synthetic-session"

    private fun base64(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray())
    private fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    @Test
    fun browsingDoesNotBroadenTheExactCertificateOriginMatcher() {
        val carneJovenPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia"))
        val carneJovenPage = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"

        val uppercaseTarget = "https://WS235.JUNTADEANDALUCIA.ES:443/authenticationFacade?action=test"
        val uppercaseDecision = carneJovenPolicy.decide(uppercaseTarget, carneJovenPage)
        assertEquals(NavigationDecision.AllowInWebView, uppercaseDecision)

        val httpTarget = "http://ws235.juntadeandalucia.es/authenticationFacade"
        val httpDecision = carneJovenPolicy.decide(httpTarget, carneJovenPage)
        assertTrue(httpDecision is NavigationDecision.Block)
        assertEquals(
            NavigationBlockReason.INSECURE_HTTP,
            (httpDecision as NavigationDecision.Block).reason,
        )

        val portTarget = "https://ws235.juntadeandalucia.es:8443/authenticationFacade"
        val portDecision = carneJovenPolicy.decide(portTarget, carneJovenPage)
        assertEquals(NavigationDecision.AllowInWebView, portDecision)
        assertFalse(JuntaOriginPolicy.isAllowed(Uri.parse(portTarget), ProfileId("carne-joven-andalucia")))

        val userInfoTarget = "https://user:pass@ws235.juntadeandalucia.es/authenticationFacade"
        val userInfoDecision = carneJovenPolicy.decide(userInfoTarget, carneJovenPage)
        assertTrue(userInfoDecision is NavigationDecision.Block)
        assertEquals(
            NavigationBlockReason.INVALID_URL,
            (userInfoDecision as NavigationDecision.Block).reason,
        )
    }
    private companion object {
        const val VEA_ORIGIN = "https://veaja.cloud.juntadeandalucia.es"
        const val VEA_START = "$VEA_ORIGIN/inicio/procedimiento-detalle/PEG_VEA"
        const val VEA_AUTH_FACADE = "$VEA_ORIGIN/authFacade"
        const val VEA_API_LOGIN = "https://api-veaja.cloud.juntadeandalucia.es/auth/login"
        const val VEA_API_RETURN = "https://api-veaja.cloud.juntadeandalucia.es/auth/returnLogin"
        const val VEA_API_END = "https://api-veaja.cloud.juntadeandalucia.es/auth/endLogin"
    }

}
