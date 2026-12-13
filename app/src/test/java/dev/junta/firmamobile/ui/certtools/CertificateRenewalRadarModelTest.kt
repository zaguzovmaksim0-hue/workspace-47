package dev.junta.firmamobile.ui.certtools

import androidx.compose.ui.graphics.Color
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.certificate.radar.HealthReader
import dev.junta.firmamobile.certificate.radar.RenewalNotice
import dev.junta.firmamobile.certificate.radar.evaluateCertificateRenewalRadar
import dev.junta.firmamobile.certhealth.PolicyHint
import dev.junta.firmamobile.certhealth.SyntheticPfx
import dev.junta.firmamobile.lockpolicy.VaultSample
import dev.junta.firmamobile.lockpolicy.VaultWindow
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.homeExpiryDate
import dev.junta.firmamobile.ui.renewalDate
import dev.junta.firmamobile.ui.theme.FirmaDarkColors
import dev.junta.firmamobile.ui.theme.FirmaLightColors
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateRenewalRadarModelTest {
    @Test fun everyDisplayedRenewalDayFollowsTheFirstSupportedLanguageOrSpanish() {
        val russian = Locale.forLanguageTag("ru-RU")
        val unsupported = listOf(russian, Locale.JAPAN)
        val spanish = Locale.forLanguageTag("es-ES")
        val sample = Instant.parse("2029-08-26T12:00:00Z")
        val day = sample.atZone(ZoneOffset.UTC).toLocalDate()
        assertEquals("26 ago 2029", renewalDate(day, effectiveHomeLocale(unsupported)))
        for (language in listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES")) {
            val chosen = Locale.forLanguageTag(language)
            val selected = effectiveHomeLocale(unsupported + chosen + spanish)
            for (offset in 0L..365L) {
                val result = renewalDate(day.plusDays(offset), selected)
                val expected = homeExpiryDate(sample.plus(offset, ChronoUnit.DAYS), ZoneOffset.UTC, chosen)
                assertEquals(expected, result)
                assertTrue(result.none { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC })
            }
        }
    }

    @Test fun aHealthyCertificateIsNeverRenderedAsAnAlertInEitherTheme() {
        val expected = listOf(FirmaLightColors to Color(0xFF2A7359), FirmaDarkColors to Color(0xFF4ADE80))
        for ((colors, current) in expected) {
            for (notice in RenewalNotice.entries) {
                val color = colors.renewalBarColor(notice)
                assertEquals(notice == RenewalNotice.CURRENT, color == current)
                assertEquals(notice == RenewalNotice.EXPIRED, color == colors.ledAlert)
                assertEquals(notice in setOf(RenewalNotice.SOON, RenewalNotice.FNMT_SOON), color == colors.ledWarn)
            }
        }
    }

    private val now = Instant.parse("2028-03-20T12:00:00Z")
    private val leaf = CertificateSummary("Private name", "FNMT", now.minusSeconds(12), now.plusSeconds(1))

    @Test
    fun noIssuerStringOrNonPersonalPolicyCanTriggerThePersonalRenewalWindow() {
        for (hint in PolicyHint.entries + listOf(null)) {
            val radar = evaluateCertificateRenewalRadar(leaf, now, hint)
            assertEquals(hint == PolicyHint.FNMT_PERSONAL, radar.notice == RenewalNotice.FNMT_SOON)
            assertTrue("Private name" !in radar.toString())
        }
    }

    @Test
    fun madridCalendarUsesInclusiveSixtiethDayButNeverRecommendsEarlyOrLateRenewal() {
        val expires = now.plus(60, ChronoUnit.DAYS)
        val active = leaf.copy(validUntil = expires)
        val hint = PolicyHint.FNMT_PERSONAL
        assertEquals(RenewalNotice.FNMT_SOON, evaluateCertificateRenewalRadar(active, now, hint).notice)
        assertEquals(RenewalNotice.FNMT_SOON, evaluateCertificateRenewalRadar(active, expires, hint).notice)
        assertEquals(RenewalNotice.EXPIRED, evaluateCertificateRenewalRadar(active, expires.plusNanos(1), hint).notice)
        assertEquals(RenewalNotice.FUTURE, evaluateCertificateRenewalRadar(active, now.minusSeconds(15), hint).notice)
    }

    @Test
    fun previewNeedsBothAnActiveMatchingIdentityAndASecureForegroundWindow() = runBlocking {
        val session = CertificateSession(Clock.fixed(SyntheticPfx.now, ZoneOffset.UTC), monotonicNanos = { 1L })
        val summary = CertificateSummary("Local", "Issuer", SyntheticPfx.start, SyntheticPfx.end)
        val publicCertificate = SyntheticPfx.leaf(key = SyntheticPfx.ec)
        val identity = UnlockedIdentity(
            SyntheticPfx.ec.private,
            publicCertificate,
            listOf(publicCertificate, SyntheticPfx.issuer, SyntheticPfx.root),
            summary,
        )
        session.unlock(identity)
        val reader = HealthReader(session, summary)
        var sample = VaultSample(0, VaultWindow.UNAVAILABLE)
        val guard = ReadingGuard(reader) { sample }
        reader.watch(guard::conceal).use {
            guard.read(SyntheticPfx.now, null)
            assertNull(guard.reading)
            sample = VaultSample(1, VaultWindow.SECURE_FOREGROUND)
            guard.read(SyntheticPfx.now, null)
            assertEquals(PolicyHint.FNMT_PERSONAL, guard.reading?.details?.policy)
            sample = VaultSample(60_001, VaultWindow.SECURE_FOREGROUND)
            guard.onFocus(true, SyntheticPfx.now.plusSeconds(60))
            assertNull(guard.reading)
            guard.read(SyntheticPfx.now, null)
            assertTrue(guard.reading != null)
            guard.onFocus(false, SyntheticPfx.now)
            guard.onFocus(true, SyntheticPfx.now)
            assertNull(guard.reading)
            guard.read(SyntheticPfx.now, null)
            assertTrue(guard.reading != null)
            session.lock()
            assertNull(guard.reading)
            session.unlock(identity)
            assertNull(reader.inspect(SyntheticPfx.now, null))
        }
    }
}
