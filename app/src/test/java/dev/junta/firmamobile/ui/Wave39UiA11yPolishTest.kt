package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.browser.download.DocumentDownloadScreen
import dev.junta.firmamobile.browser.download.DocumentDownloadState
import dev.junta.firmamobile.browser.download.DownloadPresentation
import dev.junta.firmamobile.browser.download.SavedDownloadActions
import dev.junta.firmamobile.catalog.CatalogFooterTips
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.RegionPickerSearchContent
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.history.verificationJournalDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave39UiA11yPolishTest {
    @get:Rule val rule = createComposeRule()

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun downloadOfferAndSavedReceiptTitlesExposeHeadingSemantics() {
        val saved = checkNotNull(
            SavedDownloadActions.confirmed(
                Uri.parse("content://example.provider/doc/1"),
                "Receipt.pdf",
                "application/pdf",
                SAMPLE_BYTES,
            ),
        )
        rule.setContent {
            JuntaFirmaTheme {
                DocumentDownloadScreen(
                    plan = null,
                    presentation = DownloadPresentation(DocumentDownloadState.SAVED, SAMPLE_BYTES, saved = saved),
                    onStart = {},
                    onSave = {},
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText(text(R.string.saved_receipt_title))
            .assert(isHeading)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun downloadOfferAndPopupHeaderExposeHeadingSemantics() {
        rule.setContent {
            JuntaFirmaTheme {
                Column {
                    BrowserPopupHeader(host = "sede.example.es", onClose = {})
                    DocumentDownloadScreen(
                        plan = null,
                        presentation = DownloadPresentation(DocumentDownloadState.OFFER, -1L),
                        onStart = {},
                        onSave = {},
                        onClose = {},
                    )
                }
            }
        }
        rule.onNodeWithText(text(R.string.browser_popup_title)).assert(isHeading)
        rule.onNodeWithText(text(R.string.document_download_title)).assert(isHeading)
    }

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun compactLandscapeJournalMovesHeadingIntoLazyListAndKeepsEntriesReachable() {
        RuntimeEnvironment.setFontScale(DOUBLE_FONT_SCALE)
        val journal = InMemoryOperationJournal().apply {
            repeat(LONG_JOURNAL_COUNT) { index ->
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH.plusSeconds(index.toLong()))
            }
        }
        rule.setContent { JuntaFirmaTheme { verificationJournalDialog(journal, onDismiss = {}) } }
        rule.onNodeWithText(text(R.string.verification_journal_title))
            .assert(isHeading)
            .assert(hasAnyAncestor(hasTestTag("verification-journal-list")))
        rule.onNodeWithTag("verification-journal-close").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("verification-journal-list")
            .performScrollToNode(hasTestTag("verification-journal-row-1"))
        rule.onNodeWithTag("verification-journal-row-1").assertExists()
    }

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun compactLandscapeSiteInfoMovesHeadingIntoScrollContainer() {
        RuntimeEnvironment.setFontScale(DOUBLE_FONT_SCALE)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserSiteInformationDialog(
                    profileName = "Sede",
                    host = "sede.example.es",
                    trustLabel = "HTTPS",
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithText(text(R.string.browser_site_information))
            .assert(isHeading)
            .assert(hasAnyAncestor(hasScrollAction()))
        rule.onNodeWithTag("browser-site-information-close").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun afirmaDisclosuresExposeMinHeightStateDescriptionAndScrollingHeading() {
        RuntimeEnvironment.setFontScale(DOUBLE_FONT_SCALE)
        val prompt = AfirmaRetrievalPrompt(
            token = UUID(0, 1),
            sourceOrigin = "https://sede.example.es",
            retrievalEndpoint = "https://firma.example.es/retrieve",
            loading = true,
            problem = null,
        )
        rule.setContent {
            JuntaFirmaTheme {
                AfirmaRetrievalDialog(prompt, onCancel = {}, onClose = {})
            }
        }
        val collapsed = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_collapsed),
        )
        val expanded = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_expanded),
        )
        rule.onNodeWithText(text(R.string.wave13_afirma_loading))
            .assert(isHeading)
            .assert(hasAnyAncestor(hasScrollAction()))
        val toggle = rule.onNodeWithTag("afirma-retrieval-details-toggle")
        toggle.performScrollTo().assertHeightIsAtLeast(48.dp).assert(collapsed).performClick()
        toggle.assert(expanded)
    }

    @Test
    fun afirmaTechnicalDetailsDisclosureExposesMinHeightAndStateDescription() {
        rule.setContent {
            JuntaFirmaTheme {
                AfirmaTechnicalDetails(UUID(0, 2)) { Text("detail") }
            }
        }
        val collapsed = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_collapsed),
        )
        val expanded = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_expanded),
        )
        val techToggle = rule.onNodeWithTag("wave13-afirma-details-toggle")
        techToggle.assertHeightIsAtLeast(48.dp).assert(collapsed).performClick()
        techToggle.assert(expanded)
    }

    @Test
    fun connectivityDiagnosticsDisclosureExposesMinHeightAndStateDescription() {
        val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://sede.example.es"))
        rule.setContent {
            JuntaFirmaTheme {
                BrowserConnectivityDiagnosticsSheet(
                    target = target,
                    probe = { _, _ -> ConnectivityDiagnosticResult.Reachable(1, 2, 3) },
                    onClose = {},
                )
            }
        }
        val collapsed = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_collapsed),
        )
        val expanded = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            text(R.string.native_consent_expanded),
        )
        val connShow = rule.onNodeWithText(text(R.string.wave19_connectivity_show))
        connShow.performScrollTo().assertHeightIsAtLeast(48.dp).assert(collapsed).performClick()
        rule.onNodeWithText(text(R.string.wave19_connectivity_hide)).assertHeightIsAtLeast(48.dp).assert(expanded)
    }

    @Test
    fun regionPickerSearchPlaceholderClearsRedundantSemantics() {
        val names = PortalRegionCode.entries.associateWith { R.string.region_madrid }
        rule.setContent {
            JuntaFirmaTheme {
                RegionPickerSearchContent(
                    selectedRegion = PortalRegionCode.MADRID,
                    nameResources = names,
                    heading = {},
                    location = {},
                    option = { _, label -> Text(label) },
                )
            }
        }
        val searchLabel = text(R.string.wave18_region_picker_search)
        rule.onNodeWithTag("region-picker-search").assert(hasContentDescription(searchLabel))
        rule.onAllNodesWithText(searchLabel, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun catalogLegendAndFirmaMarkStayReadableAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(DOUBLE_FONT_SCALE)
        val badgeSize = BADGE_SIZE_DP.dp
        val normalDensity = Density(density = 1f, fontScale = 1f)
        val doubleDensity = Density(density = 1f, fontScale = DOUBLE_FONT_SCALE)
        val normalStyle = firmaMarkTextStyle(badgeSize, normalDensity)
        val doubleStyle = firmaMarkTextStyle(badgeSize, doubleDensity)
        assertNotEquals(TextUnit.Unspecified, doubleStyle.lineHeight)
        assertEquals(
            with(normalDensity) { normalStyle.fontSize.toDp().value },
            with(doubleDensity) { doubleStyle.fontSize.toDp().value },
            FLOAT_TOLERANCE,
        )
        assertEquals(
            with(normalDensity) { normalStyle.lineHeight.toDp().value },
            with(doubleDensity) { doubleStyle.lineHeight.toDp().value },
            FLOAT_TOLERANCE,
        )
        assertTrue(with(doubleDensity) { doubleStyle.lineHeight.toDp() } < badgeSize)

        var markLayout: TextLayoutResult? = null
        var badgePx = 0
        rule.setContent {
            JuntaFirmaTheme {
                badgePx = with(LocalDensity.current) { badgeSize.roundToPx() }
                Column(Modifier.width(NARROW_WIDTH_DP.dp)) {
                    CatalogFooterTips()
                    ProvideTextStyle(TextStyle(lineHeight = HUGE_AMBIENT_LINE_HEIGHT_SP.sp)) {
                        FirmaMark(size = badgeSize, onTextLayout = { markLayout = it })
                    }
                }
            }
        }
        for (resId in listOf(R.string.catalog_legend_verified, R.string.catalog_legend_unverified)) {
            val label = text(resId)
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse(label, layout.hasVisualOverflow)
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
        }
        val renderedMark = requireNotNull(markLayout)
        assertFalse("FirmaMark overflowed at 200%", renderedMark.hasVisualOverflow)
        assertEquals(1, renderedMark.lineCount)
        assertTrue(renderedMark.size.height <= badgePx)
        assertTrue(renderedMark.size.width <= badgePx)
        rule.onAllNodesWithText("F", useUnmergedTree = true).assertCountEquals(0)
    }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private companion object {
        const val SAMPLE_BYTES = 1024L
        const val DOUBLE_FONT_SCALE = 2f
        const val LONG_JOURNAL_COUNT = 5
        const val NARROW_WIDTH_DP = 320
        const val BADGE_SIZE_DP = 26
        const val HUGE_AMBIENT_LINE_HEIGHT_SP = 64
        const val FLOAT_TOLERANCE = 0.01f
    }
}
