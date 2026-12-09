package dev.junta.firmamobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.ui.CertificateClockSnapshot
import dev.junta.firmamobile.ui.CertificateExpirationNotice
import dev.junta.firmamobile.ui.CertificateUnlockRetentionSelector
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
        val zone = ZoneId.of("Europe/Madrid")
        val until = Instant.parse("2026-10-19T22:02:39Z")
        val summary = CertificateSummary("Titular", "Emisor", until.minusSeconds(86400), until)
        val snapshot = CertificateClockSnapshot(until.minusSeconds(60), zone)
        val selected = mutableStateOf(CertificateUnlockRetention.FIFTEEN_MINUTES)
        val calls = mutableListOf<CertificateUnlockRetention>()
        withWave14Content({
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    CertificateExpirationNotice(summary, snapshot)
                    CertificateUnlockRetentionSelector(selected.value, true) { calls += it; selected.value = it }
                }
            }
        }) { host ->
            val locale = host.resources.configuration.locales[0]
            val shortDate = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale).withZone(zone).format(until)
            val expected = host.getString(R.string.wave12_cert_life_renewal, shortDate)
            val labels = rule.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true,
            ).fetchSemanticsNodes()
            val layouts = mutableListOf<TextLayoutResult>()
            rule.runOnIdle {
                labels.forEach { assertTrue(it.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)) }
                assertTrue(layouts.any { it.layoutInput.text.text == expected })
                assertFalse(layouts.any { it.hasVisualOverflow })
            }
            val bounds = CertificateUnlockRetention.entries.map {
                rule.onNodeWithTag("certificate-retention-${it.name}").getUnclippedBoundsInRoot()
            }
            assertTrue(bounds.all { it.width >= 48.dp && it.height >= 48.dp })
            assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top })
            val hour = rule.onNodeWithTag("certificate-retention-ONE_HOUR")
            hour.performScrollTo().performClick().assertIsSelected().performClick()
            rule.runOnIdle { assertEquals(listOf(CertificateUnlockRetention.ONE_HOUR), calls) }
        }
    }
}
