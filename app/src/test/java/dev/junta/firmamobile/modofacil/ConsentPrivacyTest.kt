package dev.junta.firmamobile.modofacil

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentPrivacyTest {
    private val document = ConsentEvidence(Payload.DOCUMENT)

    @Test
    fun sourceIsNeverInferredFromStorageAndExternalCallsNeverClaimASite() {
        val relay = "https://firma.gob.es/st?session=hidden"
        val absent = ConsentRequest(null, relay, "sign", "PAdES", document).card(Locale.ENGLISH)
        assertEquals("Requested by: Unknown · Recipient: firma.gob.es", absent.rows.first())
        assertEquals(listOf(ConsentRisk.UNKNOWN_CALLER), absent.risks())
        val external = ConsentRequest("sede.gob.es", relay, "sign", "PAdES", document.copy(externalCaller = true))
        val card = external.card(Locale.ENGLISH)
        assertEquals("Requested by: Unidentified app · Recipient: firma.gob.es", card.rows.first())
        assertEquals(listOf(ConsentRisk.EXTERNAL_CALLER), card.risks())
        val missing = ConsentRequest("sede.gob.es", null, "sign", "CAdES", document).card(Locale.ENGLISH)
        assertEquals("Requested by: sede.gob.es · Recipient: Unknown", missing.rows[0])
        assertEquals(listOf(ConsentRisk.UNKNOWN_RECIPIENT), missing.risks())
    }

    @Test
    fun compareFullEndpointsWithoutNormalizingAwayPortsOrTrustingLookalikeSuffixes() {
        val source = "https://sede.gob.es"
        val risk = ConsentRisk.DIFFERENT_RECIPIENT
        val changedPort = ConsentRequest(source, "https://sede.gob.es:8443/save", "sign", "CAdES", document)
        val portCard = changedPort.card(Locale.ENGLISH)
        assertTrue(portCard.rows[0].endsWith("sede.gob.es:8443"))
        assertEquals(setOf(ConsentRisk.CUSTOM_PORT, risk), portCard.risks().toSet())
        for (host in listOf("sede.gob.es.example.org", "gob.es", "a.sede.gob.es")) {
            val card = ConsentRequest(source, host, "sign", "CAdES", document).card(Locale.ENGLISH)
            assertTrue(card.rows[0].endsWith(host))
            assertEquals(listOf(risk), card.risks())
        }
    }

    @Test
    fun unrepresentableAddressesAreUnknownNeverTruncatedOrRepaired() {
        val bad = listOf(
            "https://sede.gob.es@another.org", "sede.gob.es/path?private", "https://xn--foo.es",
            "https://sede.gob.es:99999", "http://sede.gob.es", "https://s\u0435de.gob.es", "sede.gob.es.",
            "https://sede.gob.es\\malformed", "localhost", "127.0.0.1", "sede\u200b.gob.es", "sede.gob.es\n",
            "https://sede.gob.es\u202e.info", "a.".repeat(90) + "org", "sede.gob.es" + "a".repeat(99_000),
        )
        for (endpoint in bad) {
            val card = ConsentRequest(endpoint, endpoint, "sign", "CAdES", document).card(Locale.ENGLISH)
            assertEquals("Requested by: Unknown · Recipient: Unknown", card.rows[0])
            assertEquals(listOf(ConsentRisk.UNKNOWN_CALLER, ConsentRisk.UNKNOWN_RECIPIENT), card.risks())
        }
    }

    @Test
    fun rawDescriptionsCannotEnterRowsWarningsOrLogs() {
        val secret = "PRIVATE-MARKER"
        val request = ConsentRequest(
            "https://sede.gob.es/$secret", "https://other.es/save?id=$secret",
            "sign\n$secret", "CAdES · $secret",
        )
        val card = request.card(Locale.ENGLISH)
        assertFalse(secret in "$request $card ${card.rows} ${card.warnings}")
        assertFalse("sede.gob.es" in "$request $card")
        assertEquals("Action: Unknown operation", card.rows[1])
    }

    @Test
    fun warningsStayTypedAndOrderedEvenWhenTheSummaryOnlyShowsOne() {
        val facts = ConsentEvidence(
            Payload.DIGEST, delegated = true, legacySha1 = true, compatibilityUnverified = true,
        )
        val request = ConsentRequest("sede.gob.es", "other.es", "sign", "CAdES", facts)
        val card = request.card(Locale.ENGLISH)
        assertEquals(
            listOf(
                ConsentRisk.DIGEST_ONLY, ConsentRisk.LEGACY_ALGORITHM, ConsentRisk.DIFFERENT_RECIPIENT,
                ConsentRisk.DELEGATED, ConsentRisk.UNVERIFIED_FLOW,
            ),
            card.risks(),
        )
        assertEquals("Check: Ask to see the complete document. (+4)", card.rows.last())
        assertTrue(card.warnings.all { it.advice.isNotBlank() })
    }

    @Test
    fun seededHostileInputsAndEvidenceAreBoundedDeterministicAndLocaleIndependent() {
        val random = Random(360_036)
        val locales = listOf("es", "en", "ca", "eu", "gl").map(Locale::forLanguageTag)
        val marker = "DO_NOT_DISPLAY"
        val attacks = listOf("\u202e", "\u0000", "\n", "\u200b", "\uD800", "\u2028", ":", " ", "$marker@")
        val actions = listOf("sign", "selectcert", "batch", "cosign", "countersign", "signandsave", "clientauth")
        val formats = listOf("CAdES", "XAdES", "PAdES", null, "Batch", "FacturaE")
        repeat(4096) {
            val noise = attacks.random(random) + marker
            val facts = ConsentEvidence(
                payload = Payload.entries.random(random), delegated = random.nextBoolean(),
                legacySha1 = random.nextBoolean(), compatibilityUnverified = random.nextBoolean(),
                externalCaller = random.nextBoolean(), batchItems = listOf(null, 1, 128, -1).random(random),
            )
            val operation = actions.random(random)
            val request = ConsentRequest(
                if (random.nextBoolean()) "sede.es$noise" else "https://sede.es/$marker",
                if (random.nextBoolean()) "firma.es$noise" else "https://firma.es/?token=$marker",
                if (random.nextBoolean()) operation else operation + noise,
                if (random.nextBoolean()) formats.random(random) else "CAdES$noise",
                facts,
            )
            val locale = locales.random(random)
            val card = request.card(locale)
            assertEquals(3, card.rows.size)
            assertEquals(card.rows, request.card(locale).rows)
            assertEquals(card.risks(), request.card(Locale.ENGLISH).risks())
            assertEquals(card.risks().distinct(), card.risks())
            assertTrue(card.rows.all { it.isNotBlank() && it.length <= 240 })
            val visible = (card.rows + card.warnings.map { it.advice }).joinToString()
            assertFalse(marker in visible)
            assertFalse(visible.any { it.isISOControl() || it in "\u202e\u200b\uD800\u2028" })
            assertFalse("https://" in visible)
            if (facts.legacySha1) assertTrue(ConsentRisk.LEGACY_ALGORITHM in card.risks())
            if (facts.externalCaller) assertFalse("sede.es" in visible)
        }
    }
}
