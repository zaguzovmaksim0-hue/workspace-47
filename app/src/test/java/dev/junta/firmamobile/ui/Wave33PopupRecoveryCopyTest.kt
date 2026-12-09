package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PopupBlockReason
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave33PopupRecoveryCopyTest {
    @Test
    fun everyReasonShowsOnlyItsLocalizedAction() {
        val reasons = linkedMapOf(
            PopupBlockReason.DEPTH_LIMIT_REACHED to R.string.wave33_popup_depth,
            PopupBlockReason.OPERATION_IN_PROGRESS to R.string.wave33_popup_busy,
            PopupBlockReason.OWNER_NOT_ACTIVE to R.string.wave33_popup_owner,
            PopupBlockReason.MISSING_VALID_OWNER_URL to R.string.wave33_popup_page,
            PopupBlockReason.LEASE_UNAVAILABLE to R.string.wave33_popup_lease,
            null to R.string.wave33_popup_unknown,
        )
        assertEquals(PopupBlockReason.values().toSet(), reasons.keys.filterNotNull().toSet())
        assertEquals(6, reasons.values.toSet().size)
        val app = ApplicationProvider.getApplicationContext<Context>()
        for ((language, expected) in expectedCopy) {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val context = app.createConfigurationContext(config)
            val view = WebView(context)
            try {
                val actual = reasons.entries.map { (reason, resource) ->
                    assertEquals(resource, popupBlockNextStep(reason))
                    val phrase = context.getString(resource)
                    assertTrue("$language/$reason: length", phrase.length in 1..42)
                    assertEquals(phrase.trim(), phrase)
                    assertFalse("$language/$reason: newline", phrase.any { it.isISOControl() || it == '\u2028' || it == '\u2029' })
                    assertFalse("$language/$reason: diagnostic token", forbidden.containsMatchIn(phrase))
                    showPopupBlockFeedback(view, reason)
                    assertEquals(phrase, ShadowToast.getTextOfLatestToast())
                    phrase
                }
                assertEquals(language, expected, actual)
                assertEquals(language, reasons.size, actual.toSet().size)
            } finally {
                view.destroy()
            }
        }
    }

    private companion object {
        val forbidden = Regex(
            """(?i)(https?[:/]|www\.|[a-z0-9_-]+\.[a-z]{2,}\b|[0-9_/%#@]|\b(?:url|uri|uuid|lease|token|webview|popup|error|exception|id)\b)""",
        )
        // Ordered by reason above; explicit action fixtures also detect unintended Spanish fallback.
        val expectedCopy = mapOf(
            "es" to listOf(
                "Cierra una ventana abierta.",
                "Espera a que termine la operación.",
                "Vuelve a la ventana activa.",
                "Deja cargar la página y toca el enlace.",
                "Espera un poco y reabre el enlace.",
                "Comprueba si se abrió otra ventana.",
            ),
            "en" to listOf(
                "Close an open window.",
                "Wait for the current action to finish.",
                "Return to the active window.",
                "Let the page load, then tap the link.",
                "Wait a moment, then reopen the link.",
                "Check if another window opened.",
            ),
            "ca" to listOf(
                "Tanca una finestra oberta.",
                "Espera que acabi l’operació.",
                "Torna a la finestra activa.",
                "Deixa carregar la pàgina i toca l’enllaç.",
                "Espera un moment i reobre l’enllaç.",
                "Comprova si s’ha obert una altra finestra.",
            ),
            "eu" to listOf(
                "Itxi irekitako leiho bat.",
                "Itxaron eragiketa amaitu arte.",
                "Itzuli leiho aktibora.",
                "Orria kargatzean, sakatu esteka.",
                "Itxaron pixka bat eta ireki berriro esteka.",
                "Begiratu beste leiho bat ireki den.",
            ),
            "gl" to listOf(
                "Pecha unha xanela aberta.",
                "Agarda a que remate a operación.",
                "Volve á xanela activa.",
                "Deixa cargar a páxina e toca a ligazón.",
                "Agarda un pouco e reabre a ligazón.",
                "Comproba se se abriu outra xanela.",
            ),
        )
    }
}
