package dev.junta.firmamobile.ui.certtools

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.TextView
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.MainActivity
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.assertAllTextLayoutsReadable
import dev.junta.firmamobile.ui.settings.MaintenanceAndDiagnosticsSheet
import dev.junta.firmamobile.ui.settings.SettingsToolRegistry
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.ui.theme.FirmaLightColors
import dev.junta.firmamobile.ui.withTestFontScale
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider
import dev.junta.firmamobile.widget.FirmaWidgetState
import dev.junta.firmamobile.widget.WidgetCertStatus
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h600dp-mdpi")
class V15HealthUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "ru-rRU-w412dp-h915dp-mdpi")
    fun unsupportedSystemLanguageNeverLeaksIntoCertificateCardsOrTheirDetails() {
        val summary = CertificateSummary("Local", "Issuer", Instant.EPOCH, Instant.parse("2099-08-26T12:00:00Z"))
        val ref = StoredCertificateReference(Uri.EMPTY, "local", "application/octet-stream", null, summary)
        val state = CertificateUiState.Locked(ref, summary, error = null)
        rule.setContent { JuntaFirmaTheme { CertificateHealthEntry(state) } }
        rule.onNodeWithText("Caduca el 26 ago 2099").assertIsDisplayed()
        val bar = rule.onNodeWithTag("v15-health-bar", useUnmergedTree = true).assertIsDisplayed()
        val bounds = bar.fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val window = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 }
            val image = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
            try {
                window.draw(Canvas(image))
                val row = bounds.center.y.toInt()
                val column = bounds.left.toInt() + 8
                val current = 0xFF2A7359.toInt()
                assertEquals(current, image.getPixel(column, row))
                // Material adds 10dp above and below for accessibility. Count painted mdpi pixels, not semantics.
                val coverage = (bounds.top.toInt() until bounds.bottom.toInt()).count {
                    image.getPixel(column, it) == current
                }
                assertEquals(8, coverage)
                // The Material default end dot would paint over this unfilled portion of the track.
                assertEquals(FirmaLightColors.border.toArgb(), image.getPixel(bounds.right.toInt() - 4, row))
            } finally {
                image.recycle()
            }
        }
        rule.onNodeWithTag("v15-health-card").performClick()
        rule.onNodeWithTag("v15-health-details").assertIsDisplayed()
        rule.onNode(
            hasText("Caduca el 26 ago 2099") and hasAnyAncestor(hasTestTag("v15-health-details")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test fun compactDetailsStayProtectedAndProvideReadOnlyCardAccess() = withTestFontScale(2f) {
        val summary = CertificateSummary("Local", "Issuer", Instant.EPOCH, Instant.parse("2040-05-10T12:00:00Z"))
        val ref = StoredCertificateReference(Uri.EMPTY, "local", "application/octet-stream", null, summary)
        val state = CertificateUiState.Locked(ref, summary, error = null)
        rule.setContent { JuntaFirmaTheme { CertificateHealthEntry(state, compact = true) } }
        rule.onNodeWithTag("v15-health-compact").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("v15-health-details").assertExists()
        rule.onNodeWithTag("dnie-dates-entry").performScrollTo().assertIsDisplayed()
        rule.runOnIdle {
            val flags = checkNotNull(ShadowDialog.getLatestDialog().window).attributes.flags
            assertTrue(flags and FLAG_SECURE != 0)
        }
    }

    @Test fun settingsAreReachableWithoutTinyOrTruncatedActions() = settings()
    @Test @Config(qualifiers = "eu-rES-w320dp-h600dp-mdpi") fun narrowBasqueSettings() = settings()
    @Test @Config(qualifiers = "en-rGB-w640dp-h360dp-land-mdpi") fun shortEnglishSettings() = settings()
    @Test @Config(qualifiers = "gl-rES-w320dp-h600dp-mdpi") fun narrowGalicianSettings() = settings()
    @Test @Config(qualifiers = "ca-rES-w320dp-h600dp-mdpi") fun narrowCatalanSettings() = settings()

    @Test
    fun widgetRendersDatesAndNeverClearsAnActiveDownloadOrCarriesInput() {
        val app = RuntimeEnvironment.getApplication()
        val provider = FirmaStatusWidgetProvider
        val routes = mapOf(
            R.id.widget_firma_action_sign_pdf to provider.ACTION_SIGN_PDF,
            R.id.widget_firma_action_open_catalog to provider.ACTION_OPEN_CATALOG,
        )
        val state = FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, 0L)
        val rendered = provider.buildRemoteViews(app, state).apply(app, FrameLayout(app))
        val status = rendered.findViewById<TextView>(R.id.widget_firma_status_detail)
        assertEquals(app.getString(R.string.widget_firma_today), status.text.toString())
        routes.forEach { (id, action) ->
            rendered.findViewById<View>(id).performClick()
            val request = shadowOf(app).nextStartedActivity
            assertEquals(MainActivity::class.java.name, request.component?.className)
            assertEquals(action, request.action)
            assertEquals(0, request.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
            assertNull(request.data)
            assertNull(request.clipData)
            assertTrue(request.extras?.isEmpty != false)
        }
    }

    private fun settings() = withTestFontScale(2f) {
        rule.setContent { JuntaFirmaTheme { MaintenanceAndDiagnosticsSheet(onDismiss = {}) } }
        SettingsToolRegistry.entries.forEach { tool ->
            rule.onNodeWithTag("v15-tool-${tool.name}").performScrollTo()
                .assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        }
        assertAllTextLayoutsReadable(
            rule.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ),
            minNonEmptyNodes = SettingsToolRegistry.entries.size,
            expectedFontScale = 2f,
        )
        rule.onNodeWithTag("v15-tool-PRACTICE").performScrollTo().performClick()
        rule.onNodeWithTag("v15-lesson-CHECK_ROLE").performScrollTo().assertIsDisplayed()
    }
}
