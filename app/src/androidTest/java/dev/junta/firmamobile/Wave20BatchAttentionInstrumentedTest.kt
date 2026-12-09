package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.ui.NativeBatchResultDetails
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20BatchAttentionInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun mixedReceiptFiltersAndPagesAtTwoHundredPercent() {
        val receipt = NativeBatchReceipt(NativeBatchReceipt.Origin.SERVICE, List(32) { index ->
            val code = when (index % 4) {
                0 -> "OK"
                1 -> "ERROR_PRE"
                2 -> "SKIPPED"
                else -> "UNKNOWN"
            }
            NativeBatchReceipt.Entry("Document ${index % 3}.pdf", code, "Detail $index")
        })
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity { host ->
                activity = host
                host.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2.0f)) {
                        MaterialTheme {
                            Column(Modifier.widthIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                                NativeBatchResultDetails(receipt)
                            }
                        }
                    }
                }
            }
            rule.onNodeWithTag("native-batch-details-toggle").performScrollTo().performClick()
            rule.onNodeWithTag("native-batch-filter-attention").assertIsSelected()
            assertRows(setOf(1, 2, 3, 5, 6, 7, 9, 10))
            rule.onNodeWithTag("native-batch-technical-3").performScrollTo().performClick()
            rule.onNodeWithText(activity.getString(R.string.native_batch_status, "UNKNOWN"))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
            assertRows((0..21).filter { it % 4 != 0 }.toSet())
            rule.onNodeWithTag("native-batch-filter-all").performScrollTo().performClick().assertIsSelected()
            assertRows((0..7).toSet())
            repeat(3) {
                rule.onNodeWithTag("native-batch-show-more").performScrollTo().performClick()
            }
            assertRows((0..31).toSet())
            rule.onNodeWithTag("native-batch-show-more").assertDoesNotExist()
            rule.onNodeWithText(activity.getString(R.string.native_batch_id, 32, receipt.entries[31].documentLabel))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("native-batch-filter-attention").performScrollTo().performClick().assertIsSelected()
            assertRows(setOf(1, 2, 3, 5, 6, 7, 9, 10))
        }
    }

    private fun assertRows(expected: Set<Int>) {
        (0 until 32).forEach { index ->
            val row = rule.onNodeWithTag("native-batch-result-$index")
            if (index in expected) row.assertExists() else row.assertDoesNotExist()
        }
    }
}
