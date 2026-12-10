package dev.junta.firmamobile

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalRegionCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave18RegionPickerSearchInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun searchingClearingBackAndExplicitSelectionNeverStartNetworkOrLocation() {
        val selections = mutableListOf<PortalRegionCode>()
        withWave14Content({
            PortalCatalogScreen(
                state = PortalCatalogUiState(selectedRegion = PortalRegionCode.MADRID),
                onSearchTextChange = {},
                onSelectRegion = { selections += it },
                onUseLocation = { error("Location requires an explicit tap") },
                onOpenLocationSettings = {}, onOpenAppSettings = {}, onDismissLocationMessage = {},
                onToggleFavorite = {}, onOpenPortal = { error("No portal may open during region search") },
                onBackToCertificate = {}, onUserMessageShown = {},
            )
        }) { activity ->
            val change = activity.getString(R.string.catalog_region_change)
            val madrid = regionOption(activity.getString(R.string.region_madrid))
            val basque = regionOption(activity.getString(R.string.region_basque_country))
            rule.onNodeWithText(change).performClick()
            scrollTo(madrid)
            rule.onNode(madrid).assertIsSelected()
            rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
            val search = rule.onNodeWithTag("region-picker-search")
            search.assertIsNotFocused()
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
            rule.onNodeWithTag("region-picker-list").assertDoesNotExist()
            rule.runOnIdle { assertTrue(selections.isEmpty()) }

            rule.onNodeWithText(change).performClick()
            rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
            search.performClick().performTextReplacement("xyz-no-region")
            search.performImeAction()
            scrollTo(hasTestTag("region-picker-empty-clear"))
            rule.onNodeWithTag("region-picker-empty-clear").assertIsDisplayed().performClick()
            scrollTo(madrid)
            rule.onNode(madrid).assertIsSelected()
            rule.runOnIdle { assertTrue(selections.isEmpty()) }

            rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
            search.performClick().performTextReplacement("  PAIS   VASCO ")
            search.performImeAction()
            scrollTo(basque)
            rule.onNode(basque).assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(listOf(PortalRegionCode.BASQUE_COUNTRY), selections) }
        }
    }

    private fun scrollTo(matcher: SemanticsMatcher) =
        rule.onNodeWithTag("region-picker-list").performScrollToNode(matcher)

    private fun regionOption(name: String) =
        hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
}
