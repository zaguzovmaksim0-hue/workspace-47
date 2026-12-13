package dev.junta.firmamobile.ui.browseraddons

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.modofacil.ConsentRisk
import java.util.Locale
import java.util.UUID
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.sessionwatch.SessionEvent
import dev.junta.firmamobile.sessionwatch.SessionPhase
import dev.junta.firmamobile.sessionwatch.SessionPortal
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalWiringTest {
    @Test fun directoryNeverConfusesARecognisedPrefixWithAnOfficialHost() {
        val site = "https://sede.agenciatributaria.gob.es"
        assertEquals(R.string.v15_portal_listed, directoryLabel(site))
        val random = Random(1501)
        repeat(100) {
            val other = site + ".example" + random.nextInt(10_000) + ".org"
            assertEquals(R.string.v15_portal_unlisted, directoryLabel(other))
            assertNull(SessionPortal.fromPage(other))
        }
    }

    @Test fun onlyTheCorrectFailureFamilyCanExplainANumericCode() {
        assertEquals(R.string.v15_portal_error_mismatch, diagnosticLabel(BrowserErrorCode.SSL_ERROR, 2))
        assertEquals(R.string.v15_portal_error_redirect, diagnosticLabel(BrowserErrorCode.NETWORK_ERROR, -9))
        assertNull(diagnosticLabel(BrowserErrorCode.HTTP_ERROR, -9))
        assertNull(diagnosticLabel(BrowserErrorCode.HTTP_ERROR, 2))
    }

    @Test fun onlyCompletePublicCodesProduceAdviceAndAmbiguousCodesAreNotGuessed() {
        assertEquals(R.string.v15_portal_error_ambiguous, exactCodeHint("ERR-11"))
        assertEquals(R.string.v15_portal_error_expired, exactCodeHint("SSL_EXPIRED"))
        assertEquals(R.string.v15_portal_error_redirect, exactCodeHint("ERROR_REDIRECT_LOOP"))
        val controls = listOf(" ", "x", "\n", "\r", "\u202e", "\u200b", ":", "/")
        val codes = listOf("ERR-11", "ERR-04", "SAF_19", "ERROR_REDIRECT_LOOP")
        for (part in controls) {
            for (code in codes) {
                assertNull(exactCodeHint(part + code))
                assertNull(exactCodeHint(code + part))
            }
        }
        listOf("060", "modelo 303", "ERR-67", "ERR-11: extra", "https://example.org").forEach {
            assertNull(exactCodeHint(it))
        }
    }

    @Test fun plainReviewNeverTruncatesHazardsOrArmsUnsignedRequests() {
        val details = AfirmaConsentDetails(
            sourceOrigin = "https://sede.dgt.gob.es",
            destination = "https://other.example/receipt?discard=value",
            operation = "sign",
            format = "CAdES",
            algorithm = "SHA-1withRSA",
            payloadBytes = 20,
            payloadSha256 = null,
            providedDigestAlgorithm = "SHA-1",
        )
        val prompt = AfirmaConsentPrompt(UUID(0, 15), details, AfirmaConsentPhase.REVIEW, null, null)
        for (language in listOf("es", "en", "ca", "gl", "eu")) {
            val review = prompt.simpleRequest().card(Locale.forLanguageTag(language))
            assertEquals(3, review.rows.size)
            assertFalse(review.rows.any { it.contains("discard") })
            assertTrue(review.warnings.any { it.risk == ConsentRisk.LEGACY_ALGORITHM })
            assertTrue(review.warnings.any { it.risk == ConsentRisk.DIGEST_ONLY })
            assertFalse(prompt.canConfirm)
        }
    }

    @Test fun localDeadlineNeverClaimsThatTheServerEndedTheSession() {
        val start = Instant.parse("2026-06-01T00:00:00Z")
        val random = Random(0x15)
        repeat(100) {
            val ttl = random.nextLong(121_000, 86_400_000)
            val watch = unlockWatch(SessionPortal.AEAT, start.plusMillis(ttl), start, 0)
            assertEquals(SessionPhase.ACTIVE, watch.phase)
            assertTrue(watch.update(watch.session, ttl - 1).shouldWarn)
            val paused = watch.update(watch.session, 1, SessionEvent.Pause)
            assertFalse(paused.shouldWarn)
            val expired = paused.update(watch.session, ttl, SessionEvent.Resume)
            assertEquals(SessionPhase.EXPIRED, expired.phase)
            assertTrue(expired.shouldWarn)
            assertFalse(expired.confirmedEnded)
        }
    }
}
