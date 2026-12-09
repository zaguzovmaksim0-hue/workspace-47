package dev.junta.firmamobile.ui

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Astra10CertExpiryRetentionTest {
    @get:Rule val rule = createComposeRule()

    private val locales = listOf("es-ES", "ca-ES", "eu-ES", "gl-ES", "en-GB").map(Locale::forLanguageTag)
    private val madrid = ZoneId.of("Europe/Madrid")
    private val until = Instant.parse("2026-10-19T22:47:59Z")
    private val summary = CertificateSummary("Titular", "Emisor", until.minusSeconds(86400), until)

    @Test
    fun narrowBannerAndRadioLabelsFitAllLocalesAtDefaultScale() = checkAllLocales(1f)

    @Test
    fun narrowBannerAndRadioLabelsFitAllLocalesAt125Percent() = checkAllLocales(1.25f)

    @Test
    fun narrowBannerAndRadioLabelsFitAllLocalesAt200Percent() = checkAllLocales(2f)

    private fun checkAllLocales(size: Float) {
        val app = RuntimeEnvironment.getApplication()
        val originalScale = app.resources.configuration.fontScale
        try {
            RuntimeEnvironment.setFontScale(size)
            assertEquals(size, app.resources.configuration.fontScale, 0f)
            verifyLocalizedLabels(size)
        } finally {
            RuntimeEnvironment.setFontScale(originalScale)
        }
    }

    private fun verifyLocalizedLabels(size: Float) {
        val app = RuntimeEnvironment.getApplication()
        var locale by mutableStateOf(locales.first())
        fun configuration(lang: Locale) = Configuration(app.resources.configuration).apply {
            setLocale(lang)
        }
        rule.setContent {
            val config = configuration(locale)
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides app.createConfigurationContext(config),
                LocalDensity provides Density(LocalDensity.current.density, config.fontScale),
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        CertificateExpirationNotice(summary, CertificateClockSnapshot(until.minusSeconds(60), madrid))
                        CertificateUnlockRetentionSelector(CertificateUnlockRetention.ONE_HOUR, true) {}
                    }
                }
            }
        }
        for (lang in locales) {
            rule.runOnIdle { locale = lang }
            val results = visibleLabels()
            val expectedTime = Wave12CertLifecyclePresentation.Today.displayTimestamp(until, madrid, lang)
            val context = app.createConfigurationContext(configuration(lang))
            val expected = context.getString(R.string.wave12_cert_life_renewal, expectedTime)
            assertTrue("Missing localized banner: $expected", results.any { it.layoutInput.text.text == expected })
            assertTrue("Missing choice", results.any {
                it.layoutInput.text.text == context.getString(R.string.certificate_retention_fifteen_minutes)
            })
            assertTrue("$lang at $size: wrong text scale", results.all { it.layoutInput.density.fontScale == size })
            assertTrue("$lang at $size: clipped label", results.none { it.hasVisualOverflow })
            assertChoiceGeometry(stacked = size > 1f)
        }
    }

    @Test
    fun countdownAndDateUseSupportedLocaleEvenWhenRussianIsFirst() {
        val app = RuntimeEnvironment.getApplication()
        val russian = Locale.forLanguageTag("ru-RU")
        val requests = locales.map { listOf(russian, it) } + listOf(listOf(russian))
        var requested by mutableStateOf(requests.first())
        var days by mutableStateOf(1)
        fun config(languages: List<Locale>) = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList(*languages.toTypedArray()))
        }
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides config(requested)) {
                JuntaFirmaTheme {
                    CertificateExpirationNotice(
                        summary.copy(validFrom = until.minusSeconds(365L * 86400)),
                        CertificateClockSnapshot(until.minusSeconds(days * 86400L), madrid),
                    )
                }
            }
        }
        for (languages in requests) {
            val expectedLocale = languages.getOrElse(1) { Locale.forLanguageTag("es-ES") }
            val resources = app.createConfigurationContext(config(listOf(expectedLocale))).resources
            for (count in listOf(1, 2)) {
                rule.runOnIdle { requested = languages; days = count }
                val expectedDate = Wave12CertLifecyclePresentation.Countdown(count, true)
                    .displayTimestamp(until, madrid, expectedLocale)
                val expectedDetail = resources.getString(R.string.wave12_cert_life_renewal, expectedDate)
                val expectedCount = resources.getQuantityString(R.plurals.wave12_cert_life_days, count, count)
                val labels = visibleLabels().map { it.layoutInput.text.text }
                assertTrue(expectedDetail in labels)
                assertTrue(expectedCount in labels)
                rule.onNodeWithTag("certificate-expiration-notice")
                    .assertTextContains("20/10/2026 00:47:59 +02:00", substring = true)
            }
        }
    }

    private fun visibleLabels(): List<TextLayoutResult> {
        val nodes = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true,
        ).fetchSemanticsNodes()
        return rule.runOnIdle {
            nodes.flatMap { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                layouts
            }
        }
    }

    private fun assertChoiceGeometry(stacked: Boolean) {
        val bounds = CertificateUnlockRetention.entries.map {
            rule.onNodeWithTag("certificate-retention-${it.name}").getUnclippedBoundsInRoot()
        }
        assertTrue(bounds.all { it.width >= 48.dp && it.height >= 48.dp })
        assertTrue(bounds.zipWithNext().all { (a, b) -> if (stacked) a.bottom <= b.top else a.right <= b.left })
    }

    @Test
    fun daylightSavingDatesAndWidthThresholdsDoNotChangeThePresentedInstant() {
        val zones = listOf(madrid, ZoneId.of("Atlantic/Canary"), ZoneId.of("UTC"))
        val notices = listOf(Wave12CertLifecyclePresentation.Today, Wave12CertLifecyclePresentation.StartsLater,
            Wave12CertLifecyclePresentation.Expired, Wave12CertLifecyclePresentation.Countdown(7, true))
        val random = Random(100410)
        repeat(400) {
            val zone = zones.random(random)
            val locale = locales.random(random)
            val instant = until.plusSeconds(random.nextLong(-370L * 86400, 370L * 86400))
            val local = LocalDateTime.ofInstant(instant, zone)
            for (notice in notices) {
                val actual = notice.displayTimestamp(instant, zone, locale)
                val showsTime = notice == Wave12CertLifecyclePresentation.Today ||
                    notice == Wave12CertLifecyclePresentation.StartsLater
                if (showsTime) {
                    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                    val parsed = LocalDateTime.parse(actual, formatter.withLocale(locale))
                    assertEquals(local.withSecond(0).withNano(0), parsed)
                } else {
                    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                    assertEquals(local.toLocalDate(), LocalDate.parse(actual, formatter.withLocale(locale)))
                }
            }
            val width = random.nextInt(220, 700)
            val scale = random.nextInt(85, 201) / 100f
            if (useRetentionRadioList(width.dp, scale)) {
                assertTrue(useRetentionRadioList((width - 1).dp, scale))
                assertTrue(useRetentionRadioList(width.dp, scale + 0.1f))
            }
        }
        assertFalse(useRetentionRadioList(320.dp, 1f))
        assertTrue(useRetentionRadioList(320.dp, 1.15f))
        assertTrue(useRetentionRadioList(320.dp, 1.25f))
        assertTrue(useRetentionRadioList(700.dp, 2f))
    }
}
