package dev.junta.firmamobile.browser

import android.content.Intent
import java.net.URLEncoder
import kotlin.random.Random
import org.junit.Assert.*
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
class ExternalAppLinkTest {
    @Test fun ordinaryCustomLinkPreservesOnlyItsExactNavigationBytes() {
        val raw = "sampleauth://login/callback?state=a%2Fb&nonce=one+two#finish"
        val link = checkNotNull(ExternalAppLink.parse(raw))
        assertEquals(raw, link.uri.toString()); assertEquals("sampleauth", link.scheme)
        val intent = link.minimalIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
        assertEquals(raw, intent.dataString)
        assertNull(intent.extras); assertNull(intent.clipData); assertNull(intent.selector)
        assertNull(intent.component); assertNull(intent.`package`); assertEquals(0, intent.flags)
        assertNull(intent.type); assertNull(intent.identifier)
    }
    @Test fun chromeIntentUriIsRebuiltNotForwarded() {
        val link = checkNotNull(ExternalAppLink.parse("intent://start?state=abc#Intent;scheme=sampleauth;package=dev.synthetic.identity;action=android.intent.action.VIEW;category=android.intent.category.BROWSABLE;end"))
        assertEquals("sampleauth://start?state=abc", link.uri.toString())
        val request = link.minimalIntent()
        assertEquals("dev.synthetic.identity", request.`package`)
        assertNull(request.component); assertNull(request.selector); assertNull(request.extras)
        assertNull(request.clipData); assertEquals(0, request.flags)
    }
    @Test fun fallbackIsSeparateHttpsActionNotAnExtraSentToTheApplication() {
        val link = checkNotNull(ExternalAppLink.parse("intent://start#Intent;scheme=sampleauth;S.browser_fallback_url=https%3A%2F%2Ffallback.example%2Flogin%3Fstate%3Da%252Fb%2Bz;end"))
        assertEquals("https://fallback.example/login?state=a%2Fb+z", link.webFallback.toString())
        assertNull(link.minimalIntent().extras)
        assertEquals(link.webFallback, link.fallbackIntent()!!.data)
        assertNull(link.fallbackIntent()!!.`package`)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), link.fallbackIntent()!!.categories)
    }
    @Test fun activeComponentsSelectorsFlagsAndExtrasAreNeverAccepted() {
        for (extra in listOf("component=dev.junta.firmamobile/.MainActivity", "launchFlags=0x3", "SEL", "action=android.intent.action.SEND", "category=android.intent.category.LAUNCHER", "S.payload=secret", "i.flags=3")) {
            assertNull(extra, ExternalAppLink.parse("intent://start#Intent;scheme=sampleauth;$extra;end"))
        }
    }
    @Test fun nativeAfirmaBrowserAndSystemSchemesStayOnExistingRoutes() {
        for (scheme in listOf("afirma", "autofirma", "http", "https", "file", "content", "javascript", "data", "blob", "about", "tel", "sms", "market", "package", "android-app", "chrome", "android.settings")) {
            assertNull(scheme, ExternalAppLink.parse("$scheme://example/path"))
            assertNull(scheme, ExternalAppLink.parse("intent://example#Intent;scheme=$scheme;end"))
        }
    }
    @Test fun ownPackageAndOfficialAutofirmaCannotBeSelectedThroughGenericRouting() {
        for (pkg in listOf("dev.junta.firmamobile", "es.gob.afirma", "ES.GOB.AFIRMA", "not a package", "single", "dev..invalid")) {
            assertNull(ExternalAppLink.parse("intent://start#Intent;scheme=sampleauth;package=$pkg;end"))
        }
    }
    @Test fun unsafeFallbackNeverBecomesAutomaticAlternateNavigation() {
        for (target in listOf("http%3A%2F%2Ffallback.example", "https%3A%2F%2Fuser%40fallback.example", "https%3A%2F%2F127.0.0.1%2F", "intent%3A%2F%2Fagain", "https%3A%2F%2Ffallback.example%3A444")) {
            assertNull(ExternalAppLink.parse("intent://start#Intent;scheme=sampleauth;S.browser_fallback_url=$target;end"))
        }
    }
    @Test fun confirmedAutoFirmaStoreFallbacksAreRejectedWithoutBlockingUnrelatedLinks() {
        val blocked = listOf(
            "https://play.google.com/store/apps/details?id=es.gob.afirma",
            "https://market.android.com/details?%69d=es.gob.%61firma",
            "https://PLAY.GOOGLE.COM/store/search?q=other&q=%61utofirma",
            "https://play.google.com/store/apps/details?referrer=id%3Des.gob.afirma",
            "https://play.google.com/store/apps/details?referrer=other%3D1%26package%3DES.GOB.AFIRMA",
            "https://fallback.example/login?next=" + encode("market://details?id=es.gob.afirma"),
            "https://fallback.example/login?next=" + encode("https://play.google.com/store/apps/details?id=es.gob.%61firma"),
        )
        blocked.forEach { assertNull(it, ExternalAppLink.parse(intentWithFallback(it))) }
        val allowed = listOf(
            "https://fallback.example/login?topic=autofirma&id=es.gob.afirma",
            "https://play.google.com/store/apps/details?id=org.example.other&utm_source=autofirma",
            "https://play.google.com/store/apps/details?id=es.gob.afirma.other",
            "https://play.google.com.example.org/details?id=es.gob.afirma",
            "https://fallback.example/login?next=" + encode("https://other.example/details?id=es.gob.afirma"),
            "https://play.google.com/store/apps/details?id=org.example.other&referrer=topic%3Dautofirma",
            "https://play.google.com/store/apps/details?id=org.example.other&referrer=" +
                encode("https://other.example/details?x=1&id=es.gob.afirma"),
        )
        allowed.forEach {
            assertEquals(it, checkNotNull(ExternalAppLink.parse(intentWithFallback(it))).webFallback.toString())
        }
        assertNull(ExternalAppLink.parse(
            "intent://details?id=es.gob.%61firma#Intent;scheme=sampleauth;package=com.android.vending;end",
        ))
        assertNotNull(ExternalAppLink.parse(
            "intent://details?id=org.example.other#Intent;scheme=sampleauth;package=com.android.vending;end",
        ))
        assertNotNull(ExternalAppLink.parse("tel:+34956123456"))
        assertNotNull(ExternalAppLink.parse("mailto:ayuda@sede.es?subject=autofirma"))
    }

    @Test fun seededStoreFallbackPairsDistinguishExactTargetsFromUnrelatedMentions() {
        val random = Random(20261208)
        repeat(160) { index ->
            val host = listOf("play.google.com", "market.android.com")[random.nextInt(2)]
            val key = listOf("id", "%69d", "package")[random.nextInt(3)]
            val target = listOf("es.gob.afirma", "ES.GOB.AFIRMA", "es.gob.%61firma")[random.nextInt(3)]
            val unrelated = "org.example.app" + random.nextInt(100_000)
            val bad = "https://$host/details?$key=$target&nonce=$index"
            val good = "https://$host/details?$key=$unrelated&topic=autofirma&nonce=$index"
            val (blocked, allowed) = when (random.nextInt(3)) {
                0 -> bad to good
                1 -> "https://$host/details?referrer=" + encode("$key=$target&n=$index") to
                    ("https://$host/details?referrer=" + encode("$key=$unrelated&topic=autofirma"))
                else -> "https://fallback.example/go?next=" + encode(bad) to
                    ("https://fallback.example/go?next=" + encode(good))
            }
            assertNull(blocked, ExternalAppLink.parse(intentWithFallback(blocked)))
            assertEquals(allowed, checkNotNull(ExternalAppLink.parse(intentWithFallback(allowed))).webFallback.toString())
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun intentWithFallback(value: String): String =
        "intent://start#Intent;scheme=sampleauth;package=org.example.app;S.browser_fallback_url=${encode(value)};end"

    @Test fun duplicateOrMalformedDirectivesAreRejectedRatherThanAmbiguouslyChosen() {
        for (suffix in listOf("scheme=sampleauth;scheme=other;end", "scheme=sampleauth;package=dev.one;package=dev.two;end", "scheme=sampleauth;component=;end", "scheme=sampleauth;end;", "scheme=sampleauth", ";scheme=sampleauth;end")) {
            assertNull(suffix, ExternalAppLink.parse("intent://start#Intent;$suffix"))
        }
        assertNull(ExternalAppLink.parse("intent://start#Intent;scheme=sampleauth;S.browser_fallback_url=%GG;end"))
    }
    @Test fun queryIsNotPrintedByRequestDescription() {
        val request = checkNotNull(ExternalAppLink.parse("sampleauth://login?password=private&state=secret#token"))
        assertFalse(request.toString().contains("private")); assertFalse(request.toString().contains("secret"))
        assertFalse(request.toString().contains("password")); assertFalse(request.toString().contains("token"))
        assertTrue(request.toString().contains("sampleauth"))
    }
    @Test fun inputControlsCredentialsAndOversizeAreRejectedWithoutTruncation() {
        for (raw in listOf("sampleauth://user:password@host/", " sampleauth://host", "sampleauth://host\n", "sampleauth://host\\other", "sampleauth://host/%0dheader", "sampleauth://host/%00x", "sampleauth://host/%GG", "sampleauth://host\u202ehidden", "sampleauth://host/" + "x".repeat(16_384))) {
            assertNull(raw.take(90), ExternalAppLink.parse(raw))
        }
    }

    @Test fun contactLinksUseOnlyDialAndSendToWithCanonicalDestinations() {
        val phone = checkNotNull(ExternalAppLink.parse("TEL:+34%20(956)-123.456"))
        assertEquals("tel:+34956123456", phone.uri.toString())
        assertEquals("+34956123456", phone.contactDestination)
        assertContactIntent(phone, Intent.ACTION_DIAL)

        val email = checkNotNull(ExternalAppLink.parse("MAILTO:ayuda+portal%40sede.es?subject=Informaci%C3%B3n"))
        assertEquals("ayuda+portal@sede.es", email.contactDestination)
        assertEquals("Información", email.contactSubject)
        assertEquals("mailto:ayuda+portal@sede.es?subject=Informaci%C3%B3n", email.uri.toString())
        assertContactIntent(email, Intent.ACTION_SENDTO)
        assertFalse(email.toString().contains("ayuda"))
        assertFalse(email.toString().contains("Información"))
    }

    @Test fun contactParserRejectsAmbiguousOrPrivilegedDestinations() {
        val rejected = listOf(
            "tel:", "tel://123", "tel:12", "tel:1234567890123456", "tel:123;ext=456",
            "tel:123?call=true", "tel:*123%23", "tel:123#x", "tel:123%0A456", "tel:123%2523",
            "mailto:", "mailto:user", "mailto://user@sede.es", "mailto:user@sede.es,other@sede.es",
            "mailto:user@sede.es?body=secret", "mailto:user@sede.es?cc=other@sede.es",
            "mailto:user@sede.es?subject=ok&subject=again", "mailto:user@sede.es?subject=ok%26bcc%3Devil",
            "mailto:user@sede.es?subject=%0D%0ABcc", "mailto:user@sede.es?subject=%250a",
            "mailto:user@sede.es?subject=%E2%80%AE", "mailto:user@sede.es?subject=%FF",
            "mailto:user@sede.es?subject=%GG", "mailto:user@sede.es#fragment", "mailto:user@-sede.es",
            "mailto:" + "a".repeat(65) + "@sede.es", "mailto:user@sede.es?subject=" + "a".repeat(201),
            "intent://123#Intent;scheme=tel;end", "intent://user@sede.es#Intent;scheme=mailto;end",
            "sms:123", "file:///etc/passwd",
        )
        for (raw in rejected) assertNull(raw.take(80), ExternalAppLink.parse(raw))
    }

    @Test fun seededFiveHundredContactPairsRejectInjectionAndPreserveSafeActions() {
        val random = kotlin.random.Random(34956)
        val attacks = listOf(
            "%00", "%0a", "%0d", "%09", "%7f", "%C2%85", "%E2%80%AE", "%E2%81%A6", "%2526",
            "%26bcc%3Devil", "&attachment=content%3A%2F%2Fprivate", "#fragment", "\n", "\u0000",
        )
        repeat(500) { index ->
            val number = "+34" + random.nextInt(600000000, 999999999)
            val address = "help$index+" + random.nextInt(10000) + "@sede.es"
            val phone = checkNotNull(ExternalAppLink.parse("tel:$number"))
            val email = checkNotNull(ExternalAppLink.parse("mailto:$address?subject=Consulta%20$index"))
            assertContactIntent(phone, Intent.ACTION_DIAL)
            assertContactIntent(email, Intent.ACTION_SENDTO)
            assertEquals(number, phone.contactDestination)
            assertEquals(address, email.contactDestination)
            assertEquals("Consulta $index", email.contactSubject)
            val attack = attacks[random.nextInt(attacks.size)]
            assertNull(ExternalAppLink.parse("tel:$number$attack"))
            assertNull(ExternalAppLink.parse("mailto:$address?subject=Consulta$attack"))
            assertNull(ExternalAppLink.parse("mailto:$address?body=$index"))
            assertNull(ExternalAppLink.parse("mailto:" + "x".repeat(255 + index) + "@sede.es"))
            assertNull(ExternalAppLink.parse("intent://$number#Intent;scheme=tel;end"))
            assertNull(ExternalAppLink.parse("intent://$address#Intent;scheme=mailto;end"))
        }
    }

    private fun assertContactIntent(link: ExternalAppLink, action: String) {
        val intent = link.minimalIntent()
        assertEquals(action, intent.action)
        assertEquals(link.uri, intent.data)
        assertNull(intent.extras)
        assertNull(intent.clipData)
        assertNull(intent.component)
        assertNull(intent.selector)
        assertNull(intent.type)
        assertNull(intent.identifier)
        assertNull(intent.`package`)
        assertEquals(0, intent.flags)
        assertNull(link.fallbackIntent())
    }
}
