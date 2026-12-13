package dev.junta.firmamobile.ui.shell

import dev.junta.firmamobile.ui.CertificateUiState
import java.time.Instant
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmaShellPolicyTest {
    @Test
    fun tabsHaveStableOrderAndDoNotCompeteWithTheBrowserOrKeyboard() {
        assertEquals(listOf("Home", "Portals", "Documents", "Assistant"), FirmaTab.entries.map { it.name })
        for (browser in switches) for (keyboard in switches) for (busy in switches) {
            val model = FirmaShellState(CertificateUiState.NoCertificate(), FirmaTab.Home, browser, busy)
            assertEquals(!browser && !keyboard, model.showDock(keyboard))
            assertEquals(!busy && !browser, model.canChooseLanguage)
        }
    }

    @Test
    fun languagesMatchTheShippedLocalesAndUnsupportedLanguagesFallBackToSpanish() {
        assertEquals(listOf("es", "en", "ca", "gl", "eu"), FirmaLanguage.entries.map { it.tag })
        for (lang in FirmaLanguage.entries) assertEquals(lang, shellLanguage(Locale.forLanguageTag(lang.tag)))
        assertEquals(FirmaLanguage.ES, shellLanguage(Locale.forLanguageTag("ru-RU")))
        assertEquals(FirmaLanguage.ES, shellLanguage(Locale.ROOT))
    }

    @Test
    fun countdownNeverRoundsAPositiveFractionDownToExpiredOrRollsOverAtOneHour() {
        assertEquals("00:01", countdown(end.minusNanos(1), end))
        assertEquals("59:59", countdown(end.minusSeconds(3599), end))
        assertEquals("01:00:00", countdown(end.minusSeconds(3599).minusNanos(1), end))
        assertEquals("01:00:00", countdown(end.minusSeconds(3600), end))
        assertEquals("23:59:59", countdown(end.minusSeconds(86399), end))
        assertEquals("24:00:00", countdown(end.minusSeconds(86400), end))
        assertEquals("00:00", countdown(end, end))
        assertEquals("00:00", countdown(end.plusSeconds(1), end))
        assertNull(countdown(end, null))
    }

    @Test
    fun clockNeverExtendsOrRestartsTheLease() {
        val random = Random(0xFACE)
        repeat(2_000) {
            val seconds = random.nextInt(-86400, 86401)
            val timer = requireNotNull(countdown(end.minusSeconds(seconds.toLong()), end))
            val components = timer.split(":").map(String::toInt)
            assertEquals(if (seconds >= 3600) 3 else 2, components.size)
            assertTrue(components.takeLast(2).all { it in 0..59 })
            assertEquals(seconds.coerceAtLeast(0), components.fold(0) { acc, value -> acc * 60 + value })
        }
    }

    @Test
    fun motionCanAlwaysBeVetoedByEitherTheSystemOrTheUser() {
        for (disabled in switches) for (system in switches) {
            assertEquals(disabled || !system, reduceMotion(disabled, system))
        }
        assertTrue(AppTheme.System.isDark(systemDark = true))
        assertFalse(AppTheme.System.isDark(systemDark = false))
        assertTrue(AppTheme.Dark.isDark(systemDark = false))
        assertFalse(AppTheme.Light.isDark(systemDark = true))
    }

    private val switches = listOf(true, false)
    private val end = Instant.parse("2026-07-17T11:22:33Z")
}
