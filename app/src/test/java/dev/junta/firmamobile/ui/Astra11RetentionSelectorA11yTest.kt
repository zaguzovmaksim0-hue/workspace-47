package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Astra11RetentionSelectorA11yTest {
    @get:Rule val rule = createComposeRule()

    private val choices = CertificateUnlockRetention.entries
    private val locales = listOf("es", "en", "ca", "eu", "gl")

    @Test fun narrowOptionsHaveOneSelectedRadioAndReadableLabels() = verifyConfigurations(320)

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land")
    fun shortLandscapeOptionsHaveOneSelectedRadioAndReadableLabels() = verifyConfigurations(640)

    private fun verifyConfigurations(widthDp: Int) {
        val app = RuntimeEnvironment.getApplication()
        val random = Random(37_116)
        val cases = locales.flatMap { locale -> listOf(1f, 1.25f, 2f).map { locale to it } }.shuffled(random)
        var case by mutableStateOf(cases.first())
        var selected by mutableStateOf(choices.first())
        val events = mutableListOf<CertificateUnlockRetention>()
        rule.setContent {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(case.first))
                fontScale = case.second
            }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalContext provides app.createConfigurationContext(config),
                LocalDensity provides Density(LocalDensity.current.density, case.second),
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(widthDp.dp).verticalScroll(rememberScrollState())) {
                        CertificateUnlockRetentionSelector(selected, true) { events.add(it); selected = it }
                    }
                }
            }
        }
        for ((index, sample) in cases.withIndex()) {
            rule.runOnIdle { case = sample }
            val expected = choices.filterNot { it == selected }.random(random)
            option(expected).performScrollTo().performClick().performClick()
            assertEquals(index + 1, events.size)
            assertEquals(expected, events.last())
            assertRadioTargets(expected)
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(sample.first))
            }
            val label = app.createConfigurationContext(config).getString(R.string.certificate_retention_fifteen_minutes)
            option(CertificateUnlockRetention.FIFTEEN_MINUTES).assertTextContains(label)
            assertWrapping(sample.second)
        }
    }

    @Test
    fun recreatingTheSelectorHonorsItsOwnerWithoutReplayingSelection() {
        val tester = StateRestorationTester(rule)
        val events = mutableListOf<CertificateUnlockRetention>()
        var ownerChoice by mutableStateOf(CertificateUnlockRetention.FIFTEEN_MINUTES)
        tester.setContent {
            JuntaFirmaTheme {
                CertificateUnlockRetentionSelector(ownerChoice, true) { events.add(it); ownerChoice = it }
            }
        }
        option(CertificateUnlockRetention.ONE_DAY).performClick()
        tester.emulateSavedInstanceStateRestore()
        assertRadioTargets(CertificateUnlockRetention.ONE_DAY)
        // A new certificate's default must win over a previous certificate's longer period.
        rule.runOnIdle { ownerChoice = CertificateUnlockRetention.FIFTEEN_MINUTES }
        tester.emulateSavedInstanceStateRestore()
        assertRadioTargets(CertificateUnlockRetention.FIFTEEN_MINUTES)
        assertEquals(listOf(CertificateUnlockRetention.ONE_DAY), events)
    }

    private fun assertRadioTargets(selected: CertificateUnlockRetention) {
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        choices.forEach { choice ->
            val node = option(choice)
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected == choice))
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("${choice.name}: $bounds", bounds.width >= 48.dp && bounds.height >= 48.dp)
        }
    }

    private fun assertWrapping(scale: Float) {
        val nodes = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(nodes.size >= choices.size + 2)
        rule.runOnIdle {
            nodes.forEach { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                layouts.forEach {
                    assertEquals(scale, it.layoutInput.density.fontScale, 0f)
                    assertFalse(it.layoutInput.text.text, it.hasVisualOverflow)
                }
            }
        }
    }

    private fun option(choice: CertificateUnlockRetention) = rule.onNodeWithTag("certificate-retention-${choice.name}")
}
