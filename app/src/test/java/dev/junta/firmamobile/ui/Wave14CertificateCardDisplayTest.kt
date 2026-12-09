package dev.junta.firmamobile.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w600dp-h960dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave14CertificateCardDisplayTest {
    @get:Rule val rule = createComposeRule()
    private val clock = CertificateClockSnapshot(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC)
    private val locale = effectiveHomeLocale(listOf(Locale.forLanguageTag("es-ES")))

    private fun printedDate(instant: Instant) = homeExpiryDate(instant, clock.zone, locale)

    @Test fun wideReaderShowsOnlyTheTrueCountFromTheVeryFirstFrame() {
        rule.mainClock.autoAdvance = false
        val certificate = summary(1095)
        rule.setContent { JuntaFirmaTheme { FirmaValidityDisplay(certificate, clock, Modifier.width(520.dp)) } }

        repeat(3) {
            rule.onAllNodesWithText("1095", useUnmergedTree = true).assertCountEquals(1)
            rule.onAllNodesWithText("0", useUnmergedTree = true).assertCountEquals(0)
            rule.onNodeWithText(printedDate(certificate.validUntil), useUnmergedTree = true).assertExists()
            rule.mainClock.advanceTimeBy(96)
        }
    }

    @Test fun narrowReaderReflowsTheActualExpiryBelowTheCountAtEveryBoundary() {
        val random = Random(142006)
        val offsets = (listOf(-365, 0, 1, 7, 30, 1095) + List(10) { random.nextInt(-365, 1096) })
            .distinct().shuffled(random)
        var offset by mutableStateOf(offsets.first())
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme { FirmaValidityDisplay(summary(offset), clock, Modifier.width(320.dp)) }
            }
        }
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        for (sample in offsets) {
            rule.runOnIdle { offset = sample }
            val days = sample.coerceAtLeast(0)
            val label = resources.getQuantityString(R.plurals.certificate_validity_days_left, days, days)
            val count = rule.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val date = rule.onNodeWithText(printedDate(summary(sample).validUntil), useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue("Date overlaps the count at offset $sample", date.top >= count.bottom)
            assertTrue("Invisible expiry at offset $sample", date.right > date.left && date.bottom > date.top)
            rule.onNodeWithContentDescription(label, substring = true).assertExists()
        }
        rule.onNodeWithText(resources.getString(R.string.display_today), useUnmergedTree = true).assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun longHolderAndUnbrokenIdentifierWrapCompletelyAtDoubleFontSize() {
        val owner = "MARÍA JOSÉ GARCÍA FERNÁNDEZ DE LA TORRE"
        val id = "FIRMA" + "1234567890".repeat(4)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        FirmaCardReader(insertedKey = null) {
                            FirmaCard {
                                FirmaCardField("Titular", owner, "Titular: $owner", mono = true, maxLines = 2)
                                FirmaCardField("Id", id, "Id: $id", mono = true)
                            }
                        }
                    }
                }
            }
        }
        for (value in listOf(owner, id)) {
            val action = rule.onNodeWithText(value, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!
            val results = mutableListOf<TextLayoutResult>()
            rule.runOnIdle { assertTrue(action(results)) }
            val layout = results.single()
            assertTrue("Expected wrapping of $value", layout.lineCount > 1)
            assertFalse("Clipped $value", layout.hasVisualOverflow)
            assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
            assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        }
    }

    private fun summary(days: Int) = CertificateSummary(
        ownerName = "Titular de prueba",
        issuerName = "Emisor de prueba",
        validFrom = clock.now.minus(400, ChronoUnit.DAYS),
        validUntil = clock.now.plus(days.toLong(), ChronoUnit.DAYS),
    )
}
