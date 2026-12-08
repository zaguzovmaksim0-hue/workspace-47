package dev.junta.firmamobile.browser

import java.net.IDN
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegionalContactAndHttpAuthScopeTest {
    @Test fun canonicalUnicodeAndAsciiNamesShareOnlyTheSameDefaultHttpsOrigin() {
        val ascii = IDN.toASCII("españa.example")
        val scope = checkNotNull(HttpAuthScope.from("https://$ascii:443/registro", "españa.example", "Trámite"))
        assertEquals("https://$ascii", scope.pageOrigin)
        assertEquals(false, scope.challengeTransportVerified)
        assertNull(HttpAuthScope.from(null, "españa.example", "Trámite"))
        assertNull(HttpAuthScope.from("", "españa.example", "Trámite"))
        assertNull(HttpAuthScope.from("http://$ascii/", "españa.example", "Trámite"))
        assertNull(HttpAuthScope.from("https://$ascii:8443/registro", "españa.example", "Trámite"))
        assertNull(HttpAuthScope.from("https://$ascii/", "otra.example", "Trámite"))
    }

    @Test fun seededUnicodeHostSpellingsMatchOnlyTheirOwnProtectionSpace() {
        val random = Random(904612)
        val names = listOf("aía", "coruña", "tràmits", "plaça", "acción")
        repeat(75) { n ->
            val unicode = "${names.random(random)}$n.example"
            val ascii = IDN.toASCII(unicode)
            val forms = listOf(unicode, ascii, Normalizer.normalize(unicode, Normalizer.Form.NFD))
            val uri = "https://${forms.random(random)}:443/cita"
            val host = forms.random(random)
            val scope = checkNotNull(HttpAuthScope.from(uri, host, "Área"))
            assertEquals(ascii, scope.server)
            assertEquals(443, scope.port)
            assertEquals(false, scope.challengeTransportVerified)
            assertNull(HttpAuthScope.from(null, host, "Área"))
            assertNull(HttpAuthScope.from(uri.replace("https://", "http://"), host, "Área"))
            assertNull(HttpAuthScope.from(uri.replace(":443/", ":${random.nextInt(444, 65536)}/"), host, "Área"))
            assertNull(HttpAuthScope.from(uri, "otra-$host", "Área"))
            assertNull(HttpAuthScope.from(uri.replace(":443/", ":8443/"), host, "Área"))
        }
    }

    @Test fun catalanContactSubjectSurvivesOneEncodingRoundTrip() {
        val subject = "Sol·licitud d’informació de l'Ajuntament"
        val link = checkNotNull(ContactLinkPolicy.parse(mail(subject)))
        assertEquals(subject, link.subject)
        assertEquals(mail(subject), link.uri)
    }

    @Test fun seededPunctuationStaysInsideOneBoundedMailSubject() {
        val random = Random(904613)
        repeat(72) {
            val subject = listOf("Sol·licitud", "d’inscripció", "d'alta", "València", "A Coruña")
                .shuffled(random).take(random.nextInt(1, 6)).joinToString(" ")
            val link = checkNotNull(ContactLinkPolicy.parse(mail(subject)))
            assertEquals(subject, link.subject)
            assertEquals("ajuda@sede.example", link.destination)
            assertEquals(link.uri, ContactLinkPolicy.parse(link.uri)?.uri)
            assertNull(ContactLinkPolicy.parse(mail(subject) + "&cc=altre"))
        }
    }

    private fun mail(subject: String) = "mailto:ajuda@sede.example?subject=" +
        URLEncoder.encode(subject, "UTF-8").replace("+", "%20")
}
