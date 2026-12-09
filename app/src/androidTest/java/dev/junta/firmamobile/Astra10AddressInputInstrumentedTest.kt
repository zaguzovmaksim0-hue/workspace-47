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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.CatalogAddressCard
import dev.junta.firmamobile.catalog.CatalogAddressInput
import dev.junta.firmamobile.ui.PublicWebOpenDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Astra10AddressInputInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun systemLargeTextDialogClearsWithoutNavigationAndImeOpensTheExactAddressOnce() {
        withRealLargeText {
            val opened = mutableListOf<URI>()
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    assertEquals(2f, activity.resources.configuration.fontScale, 0f)
                    activity.setContent { JuntaFirmaTheme { PublicWebOpenDialog({ opened += it }, {}) } }
                }
                val field = rule.onNodeWithTag("public-web-address")
                val clear = rule.onNodeWithTag("public-web-address-clear")
                val confirm = rule.onNodeWithTag("public-web-open-confirm")
                val destination = "sede.administracion.gob.es/cita?origen=a%2Fb#paso"
                clear.assertDoesNotExist()
                field.performTextReplacement("http://sede.example.es")
                field.performImeAction()
                confirm.assertIsNotEnabled()
                clear.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
                clear.assertDoesNotExist()
                field.performTextReplacement(destination)
                val layouts = mutableListOf<TextLayoutResult>()
                rule.onNodeWithTag("public-web-destination", true).performScrollTo()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                assertFalse(layouts.single().hasVisualOverflow)
                field.performImeAction()
                confirm.assertIsNotEnabled()
                rule.runOnIdle { assertEquals(listOf(URI("https://$destination")), opened) }
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun catalogInvalidGoAnnouncesOnlyTheErrorAndCorrectionOpensOnce() {
        val valid = "sede.administracion.gob.es/cita?origen=a%2Fb#paso"
        checkCatalogAtRealScales(listOf("http://$valid" to valid))
    }

    @Test
    @SdkSuppress(minSdkVersion = 36)
    fun seededCatalogEditsAnnounceOnlySubmittedErrorsAndOpenExactCorrectedUri() {
        val random = Random(0xA10330)
        val cases = List(8) { index ->
            val host = "sede-${random.nextInt(10000)}.example.es"
            val valid = "$host/cita?ticket=${random.nextInt(100000)}%2F$index#paso"
            val invalid = if (random.nextBoolean()) "http://$valid" else "ftp://$valid"
            invalid to valid
        }
        checkCatalogAtRealScales(cases)
    }

    private fun checkCatalogAtRealScales(cases: List<Pair<String, String>>) {
        for (scale in listOf(1f, 2f)) {
            withRealFontScale(scale) {
                checkCatalogCases(scale, cases)
            }
        }
    }

    private fun checkCatalogCases(scale: Float, cases: List<Pair<String, String>>) {
        val draft = mutableStateOf(CatalogAddressInput.empty())
        val opened = mutableListOf<URI>()
        lateinit var invalidMessage: String
        lateinit var exampleMessage: String
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                invalidMessage = activity.getString(R.string.wave12_catalog_address_invalid)
                exampleMessage = activity.getString(
                    R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST,
                )
                activity.setContent {
                    JuntaFirmaTheme {
                        Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                            CatalogAddressCard(
                                draft.value,
                                { draft.value = draft.value.edit(it) },
                                {},
                                { draft.value = draft.value.clear() },
                                {
                                    val submission = draft.value.submit()
                                    draft.value = submission.state
                                    submission.destination?.let { opened += it }
                                },
                            )
                        }
                    }
                }
            }
            rule.onNodeWithTag("catalog-address-card").assertWidthIsEqualTo(320.dp)
            for ((invalid, valid) in cases) {
                rule.runOnIdle {
                    draft.value = CatalogAddressInput.empty()
                    opened.clear()
                }
                rule.onNodeWithText(exampleMessage, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                assertNoCatalogAnnouncement()
                checkCatalogCorrection(invalid, valid, invalidMessage, opened)
            }
        }
    }

    private fun checkCatalogCorrection(
        invalid: String,
        valid: String,
        invalidMessage: String,
        opened: List<URI>,
    ) {
        val field = rule.onNodeWithTag("public-web-address")
        val error = rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true)
        val host = rule.onNodeWithTag("catalog-address-host", useUnmergedTree = true)
        val confirm = rule.onNodeWithTag("public-web-open-confirm")
        field.performScrollTo().performTextReplacement(valid)
        host.performScrollTo().assertIsDisplayed()
        assertNoCatalogAnnouncement()
        field.performScrollTo().performTextReplacement(invalid)
        assertNoCatalogAnnouncement()
        field.performImeAction()
        error.performScrollTo().assertIsDisplayed().assertTextEquals(invalidMessage)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), true).assertCountEquals(1)
        rule.runOnIdle { assertTrue(opened.isEmpty()) }

        field.performScrollTo().performTextReplacement(valid)
        host.performScrollTo().assertIsDisplayed()
        assertNoCatalogAnnouncement()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
        field.performScrollTo().performImeAction()
        confirm.performScrollTo().assertIsNotEnabled()
        assertNoCatalogAnnouncement()
        rule.runOnIdle { assertEquals(listOf(URI("https://$valid")), opened) }
    }

    private fun assertNoCatalogAnnouncement() {
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), true).assertCountEquals(0)
    }

    private fun withRealLargeText(checkDialog: () -> Unit) = withRealFontScale(2f, checkDialog)

    private fun withRealFontScale(scale: Float, checkDialog: () -> Unit) {
        val original = shell("get system font_scale")
        require(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            shell("put system font_scale $scale")
            assertEquals(scale, shell("get system font_scale").toFloat(), 0f)
            rule.waitUntil(timeoutMillis = 10_000) { context.resources.configuration.fontScale == scale }
            checkDialog()
        } finally {
            if (original == "null") shell("delete system font_scale") else shell("put system font_scale $original")
            assertEquals(original, shell("get system font_scale"))
            val restored = original.toFloatOrNull() ?: 1f
            rule.waitUntil(timeoutMillis = 10_000) { context.resources.configuration.fontScale == restored }
        }
    }

    private fun shell(arguments: String): String {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        return ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("settings --user current $arguments"))
            .bufferedReader().use { it.readText().trim() }
    }
}
