package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.LocaleList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.os.ConfigurationCompat
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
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
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w412dp-h915dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave26HomeOneScreenAndLocaleTest {
    @get:Rule val rule = createComposeRule()
    private val spanish = Locale.forLanguageTag("es-ES")
    private val supported = listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES").map(Locale::forLanguageTag)
    private val russian = Locale.forLanguageTag("ru-RU")

    @Test fun localeSelectionAndDatesPreserveSupportedTags() {
        val unsupported = listOf(russian, Locale.forLanguageTag("ar-EG"), Locale.JAPAN)
        val random = Random(9912029)
        val dates = listOf(Instant.parse("2025-08-01T00:00:00Z"), Instant.parse("2029-08-26T00:00:00Z")) +
            List(198) { Instant.EPOCH.plus(random.nextLong(0, 40000), ChronoUnit.DAYS) }
        val cyrillic = Regex("""\p{IsCyrillic}""")
        assertEquals(spanish, effectiveHomeLocale(emptyList()))
        assertEquals(spanish, effectiveHomeLocale(unsupported))
        for (locale in supported) {
            for (other in unsupported + Locale.US) {
                val list = if (other.language == "en") listOf(locale, other) else listOf(other, locale)
                assertEquals(locale, effectiveHomeLocale(list))
            }
            for (date in dates) {
                val selected = effectiveHomeLocale(listOf(russian, locale))
                assertTrue(!cyrillic.containsMatchIn(homeExpiryDate(date, ZoneOffset.UTC, selected)))
                assertTrue(!cyrillic.containsMatchIn(homeMonthLabel(date, ZoneOffset.UTC, selected)))
            }
        }
        assertEquals("ago 25", homeMonthLabel(dates[0], ZoneOffset.UTC, spanish))
        assertEquals("ago 29", homeMonthLabel(dates[1], ZoneOffset.UTC, spanish))
        assertEquals("26 ago 2029", homeExpiryDate(dates[1], ZoneOffset.UTC, spanish))
    }

    @Test fun pluralMatrixUsesAppConfigurationNotRussianSystemLanguage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val quantities = listOf(0, 1, 2, 11, 21, 60, 61, 91, 101, 991, 1000000)
        for (requested in supported + russian) {
            val config = Configuration(context.resources.configuration).apply {
                setLocales(if (requested == russian) LocaleList(russian) else LocaleList(requested, russian))
            }
            val locale = effectiveHomeLocale(config)
            val localized = context.createConfigurationContext(Configuration(config).apply { setLocale(locale) })
            val presentation = HomeLocalePresentation(locale, localized)
            for (quantity in quantities) {
                val phrase = presentation.quantity(R.plurals.home_days_remaining, quantity, quantity)
                assertTrue(phrase.contains(quantity.toString()))
                assertTrue(!Regex("""\p{IsCyrillic}""").containsMatchIn(phrase))
                if (locale.language == "es") {
                    assertEquals(if (quantity == 1) "1 día restante" else "$quantity días restantes", phrase)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "ru-rRU-w600dp-h960dp-mdpi")
    fun composedValidityFallsBackToSpanishUnderRussianConfiguration() {
        val expiry = Instant.parse("2029-08-26T00:00:00Z")
        val summary = CertificateSummary(
            "Fixture Owner", "Fixture CA", Instant.parse("2025-08-01T00:00:00Z"), expiry,
        )
        val clock = CertificateClockSnapshot(expiry.minus(991, ChronoUnit.DAYS), ZoneOffset.UTC)
        assertEquals(991L, clock.validity(summary).daysRemaining)
        var expanded by mutableStateOf(false)
        rule.setContent {
            JuntaFirmaTheme {
                val osLocales = ConfigurationCompat.getLocales(LocalConfiguration.current)
                assertEquals(russian, osLocales[0])
                val presentation = rememberHomeLocalePresentation()
                assertEquals(spanish, presentation.locale)
                FirmaValidityDisplay(
                    summary,
                    clock,
                    options = ValidityDisplayOptions(
                        mode = if (expanded) ValidityDisplayMode.EXPANDED else ValidityDisplayMode.COMPACT,
                        onToggle = { expanded = !expanded },
                        home = true,
                    ),
                )
            }
        }
        rule.onNodeWithText("991 días restantes · hasta 26 ago 2029", useUnmergedTree = true)
            .assertIsDisplayed()
        rule.onNodeWithText("ago 25", useUnmergedTree = true).assertDoesNotExist()
        assertNoCyrillicSemantics()

        rule.onNodeWithTag("certificate-validity-display").performClick()
        rule.onNodeWithText("991", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("ago 25", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("ago 29", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("26 ago 2029", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Quedan 991 días", substring = true).assertExists()
        assertNoCyrillicSemantics()
    }

    private fun assertNoCyrillicSemantics() {
        val nodes = rule.onAllNodes(SemanticsMatcher("all semantics nodes") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
        val strings = nodes.flatMap { node ->
            val config = node.config
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription))
        }
        assertTrue("Expected rendered text or accessibility labels", strings.isNotEmpty())
        assertFalse(strings.joinToString(" ").contains(Regex("""\p{IsCyrillic}""")))
    }

    @Test fun seededCompactEligibilityNeverHidesExceptionalStates() {
        val random = Random(9912029)
        val reference = fixtureReference()
        val summary = requireNotNull(reference.summary)
        val counts = listOf(0, 1, 2, 8)
        val days = listOf(-1L, 0L, 1L, 30L, 59L, 60L, 61L, 991L)
        repeat(300) {
            val count = counts.random(random)
            val unlocked = random.nextBoolean()
            val error = random.nextBoolean()
            val pending = random.nextBoolean()
            val matched = random.nextBoolean()
            val state = if (unlocked) CertificateUiState.Unlocked(reference, summary)
                else CertificateUiState.Locked(reference, summary, null)
            val keyOnly = random.nextBoolean()
            val entries = List(count) { index ->
                if (keyOnly && index == 0) {
                    StoredCertificateEntry("id-$index", 1, null, StoredSigningKeyReference(
                        1, "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
                        StoredKeystoreLevel.TEE, "b".repeat(64), "Key owner",
                    ))
                } else {
                    StoredCertificateEntry("id-$index", 1, if (index == 0 && matched) reference
                        else reference.copy(uri = Uri.parse("content://fixture/$index")))
                }
            }
            val catalog = SavedCertificatesUiState(
                entries, if (error) CertificateUiError.STORAGE_FAILURE else null, pending,
            )
            assertEquals(count == 1 && unlocked && !error && !pending && matched && !keyOnly,
                compactSavedCertificateEligible(state, catalog, savedCertificateRows(state, catalog)))
            val day = days.random(random)
            val status = CertificateValidityStatus.entries.random(random)
            assertEquals(status == CertificateValidityStatus.VALID && day > 60, compactValidityEligible(status, day))
        }
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h800dp-mdpi")
    fun narrowPlateKeepsBothEndsAndTheFullSpokenNameAboveTheChangeAction() {
        val name = "Ana-" + "certificado-".repeat(12) + "2027.p12"
        val locked = CertificateUiState.Locked(fixtureReference().copy(displayName = name, summary = null), null, null)
        var changes = 0
        rule.setContent { JuntaFirmaTheme { AppRoot(state = locked, onSelectCertificate = { changes++ }) } }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val spoken = rule.onNodeWithText(context.getString(R.string.certificate_selected, name))
        spoken.performScrollTo().assertIsDisplayed()
        val plate = rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        val getLayout = checkNotNull(plate.config[SemanticsActions.GetTextLayoutResult].action)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.runOnIdle { assertTrue(getLayout(layouts)) }
        val layout = layouts.single()
        assertEquals(1, layout.lineCount)
        assertEquals(name, layout.layoutInput.text.text)
        assertEquals(TextOverflow.MiddleEllipsis, layout.layoutInput.overflow)

        val change = rule.onNodeWithContentDescription(context.getString(R.string.home_eject_description))
        assertTrue(spoken.getUnclippedBoundsInRoot().bottom <= change.getUnclippedBoundsInRoot().top)
        change.performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, changes) }
    }

    @Test fun ordinaryHomeFitsAndDetailsExpand() {
        val previousScale = RuntimeEnvironment.getApplication().resources.configuration.fontScale
        try {
            RuntimeEnvironment.setFontScale(1f)
            showHome()
            assertEquals(0f, maxScroll(), 0f)
            rule.onNodeWithTag("home-open-portals").assertIsDisplayed()
            rule.onNodeWithTag("home-compact-saved-certificate").assertIsDisplayed()
            rule.onNodeWithTag("certificate-validity-status", useUnmergedTree = true).assertExists()
            val captions = listOf("firmar", "verificar", "diario", "avisos").map {
                rule.onNodeWithText(it, useUnmergedTree = true).getUnclippedBoundsInRoot().bottom.value
            }
            assertTrue("Quick-action captions must align", captions.max() - captions.min() <= 1f)
            val legal = rule.onNodeWithTag("open-legal-information").getUnclippedBoundsInRoot()
            val help = rule.onNodeWithTag("home-practical-help-button").getUnclippedBoundsInRoot()
            val version = rule.onNodeWithTag("home-version").getUnclippedBoundsInRoot()
            assertEquals(legal.right.value, help.right.value, 1f)
            assertEquals(legal.right.value, version.right.value, 1f)
            rule.onNodeWithText("fixture.p12", useUnmergedTree = true).assertDoesNotExist()
            rule.onNodeWithTag("certificate-validity-display").performClick()
            rule.onNodeWithText("hoy", useUnmergedTree = true).assertExists()
            rule.onNodeWithTag("saved-details-toggle-fixture").performScrollTo().performClick()
            rule.onNodeWithText("fixture.p12", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(previousScale)
        }
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun largeTextHomeRemainsScrollable() {
        val previousScale = RuntimeEnvironment.getApplication().resources.configuration.fontScale
        try {
            RuntimeEnvironment.setFontScale(2f)
            showHome()
            assertTrue(maxScroll() > 0f)
            rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("home-practical-help-button").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("saved-details-toggle-fixture").performScrollTo().performClick()
            rule.onNodeWithText("fixture.p12", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(previousScale)
        }
    }

    private fun maxScroll(): Float = rule.onNodeWithTag("home-scroll").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    private fun showHome() {
        val reference = fixtureReference()
        val entry = StoredCertificateEntry("fixture", 1, reference)
        val actions = SavedCertificatesActions(SavedCertificatesUiState(listOf(entry)), {}, {}, {})
        rule.setContent {
            JuntaFirmaTheme {
                CompositionLocalProvider(LocalSavedCertificates provides actions) {
                    AppRoot(CertificateUiState.Unlocked(reference, requireNotNull(reference.summary)))
                }
            }
        }
    }

    private fun fixtureReference(): StoredCertificateReference {
        val summary = CertificateSummary("Fixture Owner", "Fixture CA", Instant.parse("2020-01-01T00:00:00Z"),
            Instant.now().plus(991, ChronoUnit.DAYS))
        return StoredCertificateReference(Uri.parse("content://fixture/active"), "fixture.p12",
            "application/x-pkcs12", 100, summary)
    }
}
