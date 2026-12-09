package dev.junta.firmamobile

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave26HomeOneScreenInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun realFontScaleKeepsHomeActionsReachable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(previous == "null" || previous.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                rule.waitUntil(timeoutMillis = 25_000L) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseHome(scale)
            }
        } finally {
            if (previous == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $previous")
            rule.waitUntil(timeoutMillis = 25_000L) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseHome(scale: Float) {
        val summary = CertificateSummary("Fixture Owner", "Fixture CA", Instant.parse("2020-01-01T00:00:00Z"),
            Instant.now().plus(991, ChronoUnit.DAYS))
        val reference = StoredCertificateReference(Uri.parse("content://fixture/active"), "fixture.p12",
            "application/x-pkcs12", 100, summary)
        val actions = SavedCertificatesActions(SavedCertificatesUiState(listOf(
            StoredCertificateEntry("fixture", 1, reference))), {}, {}, {})
        withWave14Content({
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                AppRoot(CertificateUiState.Unlocked(reference, summary))
            }
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0.01f)
            val scroll = rule.onNodeWithTag("home-scroll").fetchSemanticsNode()
                .config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            val configuration = activity.resources.configuration
            if (scale == 1f && configuration.screenWidthDp >= 412 && configuration.screenHeightDp >= 800) {
                assertEquals(0f, scroll, 0f)
            }
            assertTrue(scroll >= 0f)
            rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("certificate-validity-display").performScrollTo().performClick()
            rule.onNodeWithTag("saved-details-toggle-fixture").performScrollTo().performClick()
            rule.onNodeWithText("fixture.p12", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("home-practical-help-button").performScrollTo().assertIsDisplayed()
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }
}
