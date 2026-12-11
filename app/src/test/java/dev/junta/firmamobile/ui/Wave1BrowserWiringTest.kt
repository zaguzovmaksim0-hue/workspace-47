package dev.junta.firmamobile.ui

import androidx.compose.ui.graphics.Color
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchEvent
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchResult
import dev.junta.firmamobile.browser.print.BrowserPdfExportResult
import dev.junta.firmamobile.browser.print.PrintExportFailureReason
import dev.junta.firmamobile.browser.print.PrintRejectionReason
import dev.junta.firmamobile.catalog.scenarios.GuidedScenarioCatalog
import dev.junta.firmamobile.catalog.scenarios.ScenarioLocale
import dev.junta.firmamobile.ui.polish.AntiFlashCoverPhase
import dev.junta.firmamobile.ui.polish.DarkWebViewAntiFlashPolicy
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave1BrowserWiringTest {

    @Test
    fun antiFlashControllerCoversInDarkModeAndRevealsOnCommitOrTimeout() {
        var nowMs = 1_000L
        val controller = BrowserAntiFlashController(darkModeEnabled = true, clockMs = { nowMs })

        controller.dispatch { now -> onPageStarted("https://sede.agenciatributaria.gob.es/", now) }
        assertEquals(AntiFlashCoverPhase.OPAQUE, controller.coverState.phase)
        assertTrue(controller.coverState.isCoverVisible)

        val navId = controller.coverState.navigationId
        controller.dispatch { onPageCommitVisible("https://sede.agenciatributaria.gob.es/") }
        assertEquals(AntiFlashCoverPhase.FADING_OUT, controller.coverState.phase)

        controller.dispatch { onFadeOutCompleted(navId) }
        assertEquals(AntiFlashCoverPhase.HIDDEN, controller.coverState.phase)

        controller.dispatch { now -> onPageStarted("https://portal.seg-social.gob.es/", now) }
        val timeoutNavId = controller.coverState.navigationId
        nowMs += DarkWebViewAntiFlashPolicy.DEFAULT_SAFETY_TIMEOUT_MS
        controller.dispatch { now -> onSafetyTimeout(now, timeoutNavId) }
        assertEquals(AntiFlashCoverPhase.FADING_OUT, controller.coverState.phase)
        assertTrue(controller.coverState.revealedByTimeout)
    }

    @Test
    fun antiFlashControllerStaysHiddenInLightModeAndClearsOnThemeSwitch() {
        val controller = BrowserAntiFlashController(darkModeEnabled = false, clockMs = { 500L })

        controller.dispatch { now -> onPageStarted("https://sede.dgt.gob.es/", now) }
        assertEquals(AntiFlashCoverPhase.HIDDEN, controller.coverState.phase)
        assertFalse(controller.coverState.isCoverVisible)

        controller.dispatch { setDarkMode(true) }
        controller.dispatch { now -> onPageStarted("https://sede.dgt.gob.es/", now) }
        assertEquals(AntiFlashCoverPhase.OPAQUE, controller.coverState.phase)

        controller.dispatch { setDarkMode(false) }
        assertEquals(AntiFlashCoverPhase.HIDDEN, controller.coverState.phase)
    }

    @Test
    fun isDarkSurfaceDistinguishesDarkAndLightSurfaces() {
        assertTrue(Color(DARK_SURFACE_ARGB).isDarkSurface)
        assertFalse(Color(LIGHT_SURFACE_ARGB).isDarkSurface)
    }

    @Test
    fun canHotSwitchCertificateRequiresUnlockedCertAndValidHttpsUrl() {
        val validUrl = "https://sede.agenciatributaria.gob.es/Sede/inicio.html"
        assertTrue(Wave1BrowserWiring.canHotSwitchCertificate(validUrl, certificateAvailable = true))
        assertFalse(Wave1BrowserWiring.canHotSwitchCertificate(validUrl, certificateAvailable = false))
        assertFalse(Wave1BrowserWiring.canHotSwitchCertificate("http://example.es/", certificateAvailable = true))
        assertFalse(Wave1BrowserWiring.canHotSwitchCertificate("https://localhost/", certificateAvailable = true))
        assertFalse(Wave1BrowserWiring.canHotSwitchCertificate("", certificateAvailable = true))
    }

    @Test
    fun resolveExportPdfLabelSupportsSpanishRegionalEnglishAndRussianLocales() {
        assertEquals(
            "Guardar o imprimir como PDF",
            Wave1BrowserWiring.resolveExportPdfLabel(Locale.forLanguageTag("es-ES")),
        )
        assertEquals(
            "Desar o imprimir com a PDF",
            Wave1BrowserWiring.resolveExportPdfLabel(Locale.forLanguageTag("ca-ES")),
        )
        assertEquals(
            "Gorde edo inprimatu PDF gisa",
            Wave1BrowserWiring.resolveExportPdfLabel(Locale.forLanguageTag("eu-ES")),
        )
        assertEquals(
            "Gardar ou imprimir como PDF",
            Wave1BrowserWiring.resolveExportPdfLabel(Locale.forLanguageTag("gl-ES")),
        )
        assertEquals(
            "Сохранить или распечатать в PDF",
            Wave1BrowserWiring.resolveExportPdfLabel(Locale.forLanguageTag("ru-RU")),
        )
        assertEquals("Save or print as PDF", Wave1BrowserWiring.resolveExportPdfLabel(Locale.ENGLISH))
    }

    @Test
    fun resolveActionNoticeReturnsLocalizedMessageForPdfAndHotSwitchOutcomes() {
        val rejected = BrowserPdfExportResult.Rejected(PrintRejectionReason.NON_HTTPS_SCHEME)
        val failed = BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        val busy = HotCertSwitchEvent(HotCertSwitchResult.BUSY)
        val ready = HotCertSwitchEvent(HotCertSwitchResult.READY_FOR_RELOAD, host = "sede.dgt.gob.es")
        val switchFailed = HotCertSwitchEvent(HotCertSwitchResult.FAILED, host = "sede.dgt.gob.es")
        val invalid = HotCertSwitchEvent(HotCertSwitchResult.INVALID_URL)

        assertNotNull(Wave1BrowserWiring.resolveActionNotice(Locale.forLanguageTag("es-ES"), pdfResult = rejected))
        assertNotNull(Wave1BrowserWiring.resolveActionNotice(Locale.ENGLISH, pdfResult = failed))
        assertNull(Wave1BrowserWiring.resolveActionNotice(Locale.forLanguageTag("es-ES"), hotSwitchEvent = busy))
        assertNotNull(Wave1BrowserWiring.resolveActionNotice(Locale.forLanguageTag("es-ES"), hotSwitchEvent = ready))
        assertNotNull(Wave1BrowserWiring.resolveActionNotice(Locale.ENGLISH, hotSwitchEvent = switchFailed))
        assertNotNull(Wave1BrowserWiring.resolveActionNotice(Locale.forLanguageTag("ru-RU"), hotSwitchEvent = invalid))
    }

    @Test
    fun guidedScenarioCatalogMatchesOfficialSpanishPortalsAndLocales() {
        val tgss = GuidedScenarioCatalog.findBestMatchForUrl("https://portal.seg-social.gob.es/wps/portal/importass")
        val aeat = GuidedScenarioCatalog.findBestMatchForUrl("https://sede.agenciatributaria.gob.es/")
        val unknown = GuidedScenarioCatalog.findBestMatchForUrl("https://example.invalid/test")

        assertNotNull(tgss)
        assertNotNull(aeat)
        assertNull(unknown)
        assertEquals(ScenarioLocale.ES, ScenarioLocale.fromLocale(Locale.forLanguageTag("ca-ES")))
        assertEquals(ScenarioLocale.EN, ScenarioLocale.fromLocale(Locale.ENGLISH))
        assertEquals(ScenarioLocale.RU, ScenarioLocale.fromLocale(Locale.forLanguageTag("ru-RU")))
    }

    private companion object {
        const val DARK_SURFACE_ARGB = 0xFF141819
        const val LIGHT_SURFACE_ARGB = 0xFFF7F5F0
    }
}
