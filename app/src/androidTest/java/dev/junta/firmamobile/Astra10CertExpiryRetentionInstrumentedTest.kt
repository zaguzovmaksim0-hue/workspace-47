package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.ui.CertificateClockSnapshot
import dev.junta.firmamobile.ui.CertificateExpirationNotice
import dev.junta.firmamobile.ui.CertificateUnlockRetentionSelector
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Astra10CertExpiryRetentionInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun todayAtMidnightReflowsAndEachOptionIsActionableOnlyOnce() {
        val original = shell("settings get system font_scale")
        val originalScale = if (original == "null" || original.isEmpty()) null else original.toFloat()
        try {
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").toFloat(), 0f)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                rule.waitUntil(timeoutMillis = 15_000) {
                    var ready = false
                    scenario.onActivity { ready = it.resources.configuration.fontScale == 2f }
                    ready
                }
                exerciseRetention(scenario)
            }
        } finally {
            if (originalScale == null) {
                shell("settings delete system font_scale")
                assertEquals("null", shell("settings get system font_scale"))
            } else {
                shell("settings put system font_scale $originalScale")
                assertEquals(originalScale, shell("settings get system font_scale").toFloat(), 0f)
            }
        }
    }

    private fun shell(command: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }
    }

    private fun exerciseRetention(scenario: ActivityScenario<ComponentActivity>) {
        val zone = ZoneId.of("Europe/Madrid")
        val until = Instant.parse("2026-10-19T22:02:39Z")
        val summary = CertificateSummary("Titular", "Emisor", until.minusSeconds(86400), until)
        val snapshot = CertificateClockSnapshot(until.minusSeconds(60), zone)
        val selected = mutableStateOf(CertificateUnlockRetention.FIFTEEN_MINUTES)
        val calls = mutableListOf<CertificateUnlockRetention>()
        lateinit var expected: String
        scenario.onActivity { host ->
            assertEquals(2f, host.resources.configuration.fontScale, 0f)
            val locale = host.resources.configuration.locales[0]
            val shortDate = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale).withZone(zone).format(until)
            expected = host.getString(R.string.wave12_cert_life_renewal, shortDate)
            host.setContent {
                JuntaFirmaTheme {
                    Column(
                        Modifier.width(320.dp).testTag("certificate-narrow-host")
                            .verticalScroll(rememberScrollState()),
                    ) {
                        CertificateExpirationNotice(summary, snapshot)
                        CertificateUnlockRetentionSelector(selected.value, true) { calls += it; selected.value = it }
                    }
                }
            }
        }
        assertNarrowLayout(expected)
        val choices = listOf(
            CertificateUnlockRetention.ONE_HOUR,
            CertificateUnlockRetention.ONE_DAY,
            CertificateUnlockRetention.FIFTEEN_MINUTES,
        )
        choices.forEach { choice ->
            val node = rule.onNodeWithTag("certificate-retention-${choice.name}")
            node.performScrollTo().assertIsDisplayed().performClick().assertIsSelected().performClick()
            rule.runOnIdle { assertEquals(choice, selected.value) }
        }
        rule.runOnIdle { assertEquals(choices, calls) }
        assertNarrowLayout(expected)
    }

    private fun assertNarrowLayout(expected: String) {
        val labels = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val layouts = mutableListOf<TextLayoutResult>()
        rule.runOnIdle {
            labels.forEach { assertTrue(it.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)) }
            assertTrue(layouts.any { it.layoutInput.text.text == expected })
            assertTrue(layouts.all { it.layoutInput.density.fontScale == 2f })
            assertFalse(layouts.any { it.hasVisualOverflow })
        }
        val host = rule.onNodeWithTag("certificate-narrow-host").getUnclippedBoundsInRoot()
        assertTrue(host.width <= 321.dp) // Allow for rounding to physical pixels.
        val bounds = CertificateUnlockRetention.entries.map {
            rule.onNodeWithTag("certificate-retention-${it.name}").getUnclippedBoundsInRoot()
        }
        assertTrue(bounds.all { it.width >= 48.dp && it.height >= 48.dp })
        assertTrue(bounds.all { it.left >= host.left && it.right <= host.right })
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top })
    }
}
