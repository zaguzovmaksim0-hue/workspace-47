package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Astra12CookieCompatibilityDialogTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val menu get() = rule.onNodeWithTag("cookie-menu-fixture")
    private fun part(name: String) = rule.onNodeWithTag("cookie-compatibility-$name")

    @Test
    fun sameLiveReviewRestoresDisclosureButNeverEnablesCookiesOrReopensAfterCancel() {
        ActivityScenario.launch(ComponentActivity::class.java).use { host ->
            val view = TrustedJuntaWebView(app)
            fun mount() = host.onActivity { activity ->
                activity.setContent { CookieMenuFixture(view.thirdPartyCookies, { 4L }) }
            }
            try {
                mount()
                menu.performClick()
                part("details-toggle").performScrollTo().performClick()
                host.recreate()
                mount()
                part("details").performScrollTo().assertIsDisplayed()
                assertFalse(view.thirdPartyCookies.enabled)
                part("cancel").performClick()
                host.recreate()
                mount()
                part("confirm").assertDoesNotExist()
                menu.performClick()
                part("details").assertDoesNotExist()
            } finally {
                host.onActivity { view.destroy() }
            }
        }
    }

    @Test
    fun seededStalePageRootOrRequestNeverRestoresEvenIfPageNumberIsReused() {
        val tester = StateRestorationTester(rule)
        var view = TrustedJuntaWebView(app)
        var epoch = 1L
        val random = Random(12_036)
        try {
            tester.setContent { CookieMenuFixture(view.thirdPartyCookies, { epoch }) }
            for (cause in (0..2).shuffled(random)) {
                menu.performClick()
                part("details-toggle").performScrollTo().performClick()
                val oldEpoch = epoch
                rule.runOnIdle {
                    when (cause) {
                        0 -> epoch += random.nextInt(1, 1_000)
                        1 -> view.thirdPartyCookies.invalidatePending()
                        else -> {
                            view.destroy()
                            view = TrustedJuntaWebView(app)
                        }
                    }
                }
                tester.emulateSavedInstanceStateRestore()
                part("confirm").assertDoesNotExist()
                rule.runOnIdle { epoch = oldEpoch }
                tester.emulateSavedInstanceStateRestore()
                part("confirm").assertDoesNotExist()
                assertFalse(view.thirdPartyCookies.enabled)
                menu.performClick()
                part("details").assertDoesNotExist()
                part("cancel").performClick()
            }
        } finally {
            rule.runOnIdle { view.destroy() }
        }
    }

    @Test fun fiveLocalesWrapAtNarrowDoubleFont() = assertLocalizedLayout()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun fiveLocalesWrapAtShortLandscapeDoubleFont() = assertLocalizedLayout()

    private fun localized(lang: String) = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) },
    ).resources

    private fun assertLocalizedLayout() {
        val scale = app.resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(2f)
        val view = TrustedJuntaWebView(app)
        val languages = listOf("es", "ca", "eu", "gl", "en").shuffled(Random(12_035))
        var language by mutableStateOf(languages.first())
        try {
            rule.setContent {
                CompositionLocalProvider(LocalResources provides localized(language)) {
                    CookieMenuFixture(view.thirdPartyCookies, { 7L })
                }
            }
            menu.performClick()
            part("details-toggle").performScrollTo().performClick()
            for (lang in languages) {
                rule.runOnIdle { language = lang }
                val resources = localized(lang)
                part("details").performScrollTo().assertIsDisplayed()
                    .assertTextContains(resources.getString(R.string.wave22_cookie_details))
                part("details-toggle").assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription, resources.getString(R.string.native_consent_expanded),
                ))
                for (action in listOf("details-toggle", "confirm", "cancel")) {
                    val node = part(action)
                    if (action == "details-toggle") node.performScrollTo()
                    node.assertIsDisplayed()
                    val bounds = node.getUnclippedBoundsInRoot()
                    assertTrue("$lang $action $bounds", bounds.height >= 48.dp && bounds.width >= 48.dp)
                }
                assertDialogTextFits()
            }
        } finally {
            rule.runOnIdle { view.destroy() }
            RuntimeEnvironment.setFontScale(scale)
        }
    }

    private fun assertDialogTextFits() {
        val text = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val nodes = rule.onAllNodes(text and hasAnyAncestor(isDialog()), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.size >= 7)
        rule.runOnIdle {
            for (node in nodes) {
                val results = mutableListOf<TextLayoutResult>()
                assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results))
                for (result in results) {
                    val label = result.layoutInput.text.text
                    assertEquals(2f, result.layoutInput.density.fontScale, 0f)
                    assertFalse(label, result.hasVisualOverflow)
                    assertEquals(label, label.length, result.getLineEnd(result.lineCount - 1))
                }
            }
        }
    }
}

@Composable
private fun CookieMenuFixture(session: SessionThirdPartyCookies, epoch: () -> Long) {
    JuntaFirmaTheme {
        rememberCookieCompatibilityMenu(session, epoch) { true }?.let { menu ->
            TextButton(menu.onClick, modifier = Modifier.testTag("cookie-menu-fixture")) {
                Text(stringResource(menu.label))
            }
        }
    }
}
