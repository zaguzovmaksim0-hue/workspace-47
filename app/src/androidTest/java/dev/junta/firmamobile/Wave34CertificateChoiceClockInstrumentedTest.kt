package dev.junta.firmamobile

import android.app.LocaleManager
import android.net.Uri
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.ui.CertificateEntryChoiceActions
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalCertificateEntryChoice
import dev.junta.firmamobile.ui.certificateEntryChooser
import dev.junta.firmamobile.ui.effectiveHomeLocale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave34CertificateChoiceClockInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun datesUseEveryAppLocaleAtNarrowWidthAndRealFontScales() {
        val manager = context.getSystemService(LocaleManager::class.java)!!
        val previousLocales = manager.applicationLocales
        val previousRawScale = shell("settings get system font_scale").trim()
        val previousScale = context.resources.configuration.fontScale
        check(previousRawScale == "null" || previousRawScale.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(25_000L) { context.resources.configuration.fontScale == scale }
                for (tag in listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES")) {
                    val locales = LocaleList.forLanguageTags(tag)
                    manager.applicationLocales = locales
                    rule.waitUntil(25_000L) { manager.applicationLocales == locales }
                    exerciseChooser(Locale.forLanguageTag(tag), scale)
                }
            }
        } finally {
            try {
                manager.applicationLocales = previousLocales
                rule.waitUntil(25_000L) { manager.applicationLocales == previousLocales }
                assertEquals(previousLocales, manager.applicationLocales)
            } finally {
                if (previousRawScale == "null") shell("settings delete system font_scale")
                else shell("settings put system font_scale $previousRawScale")
                assertEquals(previousRawScale, shell("settings get system font_scale").trim())
                rule.waitUntil(25_000L) { context.resources.configuration.fontScale == previousScale }
            }
        }
    }

    private fun exerciseChooser(locale: Locale, scale: Float) {
        val choices = listOf(
            fixture(8, "2020-08-18T12:00:00Z", "2021-08-21T12:00:00Z"),
            fixture(2, "2022-08-22T12:00:00Z", "2090-08-24T12:00:00Z"),
            fixture(5, "2091-08-25T12:00:00Z", "2092-08-27T12:00:00Z"),
        )
        val reference = StoredCertificateReference(
            Uri.parse("content://fixture/wave34"), "several.p12", "application/x-pkcs12", null, null,
        )
        val selected = mutableListOf<CertificateEntryChoice>()
        var cancels = 0
        val actions = CertificateEntryChoiceActions({ selected += it }, { cancels++ })
        withWave14Content({
            CompositionLocalProvider(LocalCertificateEntryChoice provides actions) {
                Column(Modifier.width(320.dp).height(480.dp).verticalScroll(rememberScrollState())) {
                    certificateEntryChooser(CertificateUiState.Locked(reference, null, null, choices = choices))
                }
            }
        }) { activity ->
            val configuration = activity.resources.configuration
            assertEquals(scale, configuration.fontScale, 0f)
            assertEquals(locale.language, effectiveHomeLocale(configuration).language)
            val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale).withZone(ZoneId.systemDefault())
            val chooser = rule.onNodeWithTag("certificate-entry-chooser").fetchSemanticsNode()
            val expectedWidth = 320 * activity.resources.displayMetrics.density
            assertEquals(expectedWidth, chooser.boundsInRoot.width, 1f)
            for (choice in choices) {
                val tag = "certificate-entry-${choice.number}"
                val inside = hasAnyAncestor(hasTestTag(tag))
                val from = activity.getString(R.string.certificate_valid_from, formatter.format(choice.summary.validFrom))
                val until = activity.getString(R.string.certificate_valid_until, formatter.format(choice.summary.validUntil))
                checkText(rule.onNode(hasText(from) and inside, useUnmergedTree = true))
                checkText(rule.onNode(hasText(until) and inside, useUnmergedTree = true))
                rule.onNodeWithTag(tag).performScrollTo().assertIsEnabled().performClick()
            }
            rule.onNodeWithText(activity.getString(R.string.certificate_entry_cancel))
                .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
            rule.runOnIdle {
                assertEquals(choices.size, selected.size)
                choices.zip(selected).forEach { (expected, actual) -> assertSame(expected, actual) }
                assertEquals(1, cancels)
            }
        }
    }

    private fun fixture(number: Int, from: String, until: String) = CertificateEntryChoice(
        number, CertificateSummary("Fixture holder", "Fixture CA", Instant.parse(from), Instant.parse(until)),
        "fixture-$number",
    )

    private fun checkText(node: SemanticsNodeInteraction) {
        node.performScrollTo().assertIsDisplayed()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        val layouts = mutableListOf<TextLayoutResult>()
        rule.runOnIdle { assertTrue(action(layouts)) }
        val layout = layouts.single()
        assertFalse("Text overflow: " + layout.layoutInput.text, layout.hasVisualOverflow)
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
}
