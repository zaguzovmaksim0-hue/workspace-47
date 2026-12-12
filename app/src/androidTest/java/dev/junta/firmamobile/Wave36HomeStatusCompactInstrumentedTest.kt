package dev.junta.firmamobile

import android.app.LocaleManager
import android.content.res.Configuration
import android.net.Uri
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real API 36 display, font scaling and per-app locales; only synthetic certificate metadata. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36HomeStatusCompactInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val localeManager = requireNotNull(context.getSystemService(LocaleManager::class.java))

    @Test fun homeHeaderAcrossIndependentWidthAndFontScaleThresholds() {
        val originalLocales = localeManager.applicationLocales
        val originalScale = shell("settings get system font_scale").trim()
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        val originalConfig = Configuration(context.resources.configuration)
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            val cases = fixtures()
            val fonts = InstrumentedFontMatrix { shell("settings put system font_scale $it") }
            for ((width, height) in listOf(320 to 720, 390 to 844)) {
                shell("wm size ${width}x$height")
                fonts.visitBoth { scale ->
                    assertViewport(width, height, scale)
                    val selected = if (width == 320 && scale == 2f) cases else cases.take(3)
                    for (language in LANGUAGES) {
                        setLocale(LocaleList.forLanguageTags(language))
                        selected.forEach { exercise(it, language, width, scale) }
                    }
                }
            }
            // The second width ends at normal size. Verify it again for the one-screen check.
            assertViewport(390, 844, 1f)
            setLocale(LocaleList.forLanguageTags("es"))
            assertSavedCertificateFitsOneScreen(cases[2].state as CertificateUiState.Unlocked)
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            restoreIndependently(
                primary,
                listOf(
                    { setLocale(originalLocales, awaitLanguage = false) },
                    {
                        shell(if (originalScale == "null") "settings delete system font_scale"
                            else "settings put system font_scale $originalScale")
                        assertEquals(originalScale, shell("settings get system font_scale").trim())
                    },
                    {
                        shell("wm size ${originalSize ?: "reset"}")
                        assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
                    },
                    {
                        shell("wm density ${originalDensity ?: "reset"}")
                        assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
                    },
                    {
                        rule.waitUntil(timeoutMillis = TIMEOUT) {
                            val restored = context.resources.configuration
                            abs(restored.fontScale - originalConfig.fontScale) < 0.01f &&
                                restored.screenWidthDp == originalConfig.screenWidthDp &&
                                restored.screenHeightDp == originalConfig.screenHeightDp &&
                                restored.densityDpi == originalConfig.densityDpi &&
                                restored.locales == originalConfig.locales
                        }
                    },
                ),
            )
        }
    }

    private fun assertViewport(width: Int, height: Int, scale: Float) {
        val sizePattern = Regex("[0-9]+x[0-9]+")
        val effectiveSize = overrideValue("wm size", "Override size", sizePattern)
            ?: overrideValue("wm size", "Physical size", sizePattern)
        assertEquals("${width}x$height", effectiveSize)
        assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            val config = context.resources.configuration
            config.screenWidthDp == width &&
                abs(config.fontScale - scale) < 0.01f &&
                config.densityDpi == 160
        }
    }

    private fun setLocale(locales: LocaleList, awaitLanguage: Boolean = true) {
        localeManager.applicationLocales = locales
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            localeManager.applicationLocales.toLanguageTags() == locales.toLanguageTags()
        }
        assertEquals(locales.toLanguageTags(), localeManager.applicationLocales.toLanguageTags())
        if (awaitLanguage && !locales.isEmpty) {
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.locales[0].language == locales[0].language
            }
        }
    }

    private fun restoreIndependently(primary: Throwable?, actions: List<() -> Unit>) {
        var failure = primary
        actions.forEach { restore ->
            try {
                restore()
            } catch (cleanup: Throwable) {
                if (failure == null) failure = cleanup
                else if (failure !== cleanup) failure?.addSuppressed(cleanup)
            }
        }
        if (primary == null) failure?.let { throw it }
    }

    private fun exercise(case: HeaderCase, language: String, width: Int, scale: Float) {
        withWave14Content({ AppRoot(case.state) }) { activity ->
            val config = activity.resources.configuration
            assertEquals(width, config.screenWidthDp)
            assertEquals(scale, config.fontScale, 0.01f)
            assertEquals(language, config.locales[0].language)
            assertEquals(language, localeManager.applicationLocales[0].language)

            val brand = rule.onNodeWithTag("jfm-brand-title")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                .assertTextEquals(activity.getString(R.string.app_name))
                .performScrollTo().assertIsDisplayed()
            val brandBounds = assertFullBounds(brand, width)
            val renderedBrand = rule.onNodeWithTag("jfm-brand-rendered", useUnmergedTree = true)
            assertRenderedText(
                renderedBrand, activity.getString(R.string.app_name).lowercase(config.locales[0]), width, scale,
            )
            val stacked = config.screenWidthDp <= 360 || config.fontScale >= 1.5f
            val disclosure = activity.getString(R.string.unofficial_disclosure)
            val disclosureBounds = assertFullText(disclosure, width, scale)
            val status = activity.getString(case.statusRes)
            val statusBounds = assertFullText(status, width, scale, singleLine = !stacked)
            rule.onAllNodesWithText(status).assertCountEquals(1)
            rule.onNodeWithText(status)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            assertTrue("Disclosure must follow wordmark", disclosureBounds.top >= brandBounds.bottom - 1f)
            if (stacked) {
                assertTrue("Status must stack below disclosure", statusBounds.top >= disclosureBounds.bottom - 1f)
            } else {
                assertTrue("Normal status must stay beside the brand", statusBounds.left >= disclosureBounds.right - 1f)
                assertTrue("Normal status must not stack", statusBounds.top < disclosureBounds.bottom)
            }
            val validity = rule.onNodeWithTag("certificate-validity-status")
            if (case.validityRes == null) {
                validity.assertDoesNotExist()
            } else {
                validity.assertTextEquals(activity.getString(case.validityRes))
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                    .performScrollTo().assertIsDisplayed()
                val validityBounds = assertRenderedText(
                    validity, activity.getString(case.validityRes), width, scale,
                )
                assertTrue(validityBounds.top >= statusBounds.bottom - 1f)
            }
            if (case.state is CertificateUiState.Unlocked) {
                rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed()
            }
        }
    }

    // The normal home must fit with the real saved-certificate section, before any scroll or click.
    private fun assertSavedCertificateFitsOneScreen(state: CertificateUiState.Unlocked) {
        val actions = SavedCertificatesActions(
            SavedCertificatesUiState(listOf(StoredCertificateEntry("fixture", 1, state.reference))),
            {}, {}, {},
        )
        withWave14Content({
            CompositionLocalProvider(LocalSavedCertificates provides actions) { AppRoot(state) }
        }) { activity ->
            val config = activity.resources.configuration
            assertEquals(390, config.screenWidthDp)
            assertEquals(1f, config.fontScale, 0.01f)
            val scroll = rule.onNodeWithTag("home-scroll").fetchSemanticsNode()
                .config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals("Home must fit without scrolling", 0f, scroll.maxValue(), 0f)
            assertEquals(0f, scroll.value(), 0f)
            val tags = listOf(
                "home-open-portals", "certificate-validity-display",
                "open-offline-verification", "open-verification-journal",
                "open-certificate-reminder-settings", "home-compact-saved-certificate",
                "add-saved-certificate", "saved-details-toggle-fixture", "open-legal-information",
                "home-practical-help-button", "home-version",
            )
            tags.forEach { tag ->
                val node = rule.onNodeWithTag(tag).assertIsDisplayed()
                assertFullBounds(node, 390)
            }
            val signing = rule.onNodeWithContentDescription(activity.getString(R.string.local_signing_title))
                .assertIsDisplayed()
            assertFullBounds(signing, 390)
            assertEquals(0f, scroll.value(), 0f)
        }
    }

    private fun assertFullText(text: String, width: Int, scale: Float, singleLine: Boolean = false): Rect {
        val node = rule.onNodeWithText(text, useUnmergedTree = true).performScrollTo()
        return assertRenderedText(node, text, width, scale, singleLine)
    }

    private fun assertRenderedText(
        node: SemanticsNodeInteraction,
        text: String,
        width: Int,
        scale: Float,
        singleLine: Boolean = false,
    ): Rect {
        node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertEquals(1, layouts.size)
        val layout = layouts.single()
        assertEquals(text, layout.layoutInput.text.text)
        assertEquals(scale, layout.layoutInput.density.fontScale, 0.01f)
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
            assertTrue("Clipped left: $text", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped right: $text", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Clipped top: $text", layout.getLineTop(line) >= -1f)
            assertTrue("Clipped bottom: $text", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        if (singleLine) assertEquals(1, layout.lineCount)
        val bounds = assertFullBounds(node, width)
        assertEquals(layout.size.width.toFloat(), bounds.width, 2f)
        assertEquals(layout.size.height.toFloat(), bounds.height, 2f)
        return bounds
    }

    private fun assertFullBounds(node: SemanticsNodeInteraction, width: Int): Rect {
        val unclipped = node.getUnclippedBoundsInRoot()
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val density = rule.density
        assertTrue(unclipped.width > 0.dp && unclipped.height > 0.dp)
        assertTrue(unclipped.left >= 0.dp && unclipped.right <= width.dp)
        assertEquals(density.run { unclipped.width.toPx() }, bounds.width, 1f)
        assertEquals(density.run { unclipped.height.toPx() }, bounds.height, 1f)
        return bounds
    }

    private fun fixtures(): List<HeaderCase> {
        val now = Instant.now()
        val valid = CertificateSummary("Fixture Owner", "Fixture CA",
            now.minus(365, ChronoUnit.DAYS), now.plus(365, ChronoUnit.DAYS))
        val expired = valid.copy(validUntil = now.minus(30, ChronoUnit.DAYS))
        val future = valid.copy(validFrom = now.plus(30, ChronoUnit.DAYS))
        fun reference(summary: CertificateSummary) = StoredCertificateReference(
            Uri.parse("content://fixture/active"), "fixture.p12", "application/x-pkcs12", 100, summary,
        )
        return listOf(
            HeaderCase(CertificateUiState.NoCertificate(), R.string.home_status_none, null),
            HeaderCase(CertificateUiState.Locked(reference(valid), valid, null),
                R.string.home_status_locked, R.string.certificate_validity_valid),
            HeaderCase(CertificateUiState.Unlocked(reference(valid), valid), R.string.home_status_ready, null),
            HeaderCase(CertificateUiState.Locked(reference(expired), expired, null),
                R.string.home_status_locked, R.string.certificate_validity_expired),
            HeaderCase(CertificateUiState.Unlocked(reference(expired), expired),
                R.string.home_status_ready, R.string.certificate_validity_expired),
            HeaderCase(CertificateUiState.Locked(reference(future), future, null),
                R.string.home_status_locked, R.string.certificate_validity_not_yet_valid),
            HeaderCase(CertificateUiState.Unlocked(reference(future), future),
                R.string.home_status_ready, R.string.certificate_validity_not_yet_valid),
        )
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private data class HeaderCase(val state: CertificateUiState, val statusRes: Int, val validityRes: Int?)

    private companion object {
        const val TIMEOUT = 25_000L
        val LANGUAGES = listOf("es", "en", "ca", "eu", "gl")
    }
}
