package dev.junta.firmamobile.ui

import android.content.res.Configuration
import android.net.Uri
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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateReference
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
    private val layoutTolerancePx = 1f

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
    fun recreatingTheSaveableOwnerPreservesPerCertificateRetention() {
        val tester = StateRestorationTester(rule)
        val events = mutableListOf<CertificateUnlockRetention>()
        val certA = certificateReference("content://certs/a.p12", "sha-a")
        val certB = certificateReference("content://certs/a.p12", "sha-b")
        var reference by mutableStateOf<StoredCertificateReference?>(certA)
        tester.setContent {
            JuntaFirmaTheme {
                var choice by rememberCertificateUnlockRetention(reference)
                CertificateUnlockRetentionSelector(choice, true) {
                    events.add(it)
                    choice = it
                }
            }
        }
        option(CertificateUnlockRetention.ONE_DAY).performClick()
        tester.emulateSavedInstanceStateRestore()
        assertRadioTargets(CertificateUnlockRetention.ONE_DAY)
        // Transient loading (null) and restoration during loading must keep certA's selection.
        rule.runOnIdle { reference = null }
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { reference = certA }
        assertRadioTargets(CertificateUnlockRetention.ONE_DAY)
        // Switching through null to a different certificate entry must reset to the short default.
        rule.runOnIdle { reference = null }
        rule.waitForIdle()
        rule.runOnIdle { reference = certB }
        assertRadioTargets(CertificateUnlockRetention.FIFTEEN_MINUTES)
        tester.emulateSavedInstanceStateRestore()
        assertRadioTargets(CertificateUnlockRetention.FIFTEEN_MINUTES)
        assertEquals(listOf(CertificateUnlockRetention.ONE_DAY), events)
    }

    @Test
    fun appRootRestoresRetentionThroughLoadingAndResetsOnSwitchOrClear() {
        val tester = StateRestorationTester(rule)
        val certA = certificateReference("content://certs/a.p12", "sha-a")
        val certB = certificateReference("content://certs/b.p12", "sha-b")
        var uiState by mutableStateOf<CertificateUiState>(CertificateUiState.Locked(certA, null, null))
        tester.setContent {
            JuntaFirmaTheme { AppRoot(state = uiState) }
        }
        enterDurationReview()
        option(CertificateUnlockRetention.ONE_DAY).performScrollTo().performClick()
        rule.runOnIdle { uiState = CertificateUiState.LoadingReference }
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { uiState = CertificateUiState.Locked(certA, null, null) }
        enterDurationReview()
        assertRadioTargets(CertificateUnlockRetention.ONE_DAY, checkSingleHeading = false)
        rule.runOnIdle { uiState = CertificateUiState.LoadingReference }
        rule.waitForIdle()
        rule.runOnIdle { uiState = CertificateUiState.Locked(certB, null, null) }
        enterDurationReview()
        assertRadioTargets(CertificateUnlockRetention.FIFTEEN_MINUTES, checkSingleHeading = false)
        option(CertificateUnlockRetention.ONE_HOUR).performScrollTo().performClick()
        rule.runOnIdle { uiState = CertificateUiState.NoCertificate() }
        rule.waitForIdle()
        rule.runOnIdle { uiState = CertificateUiState.Locked(certB, null, null) }
        enterDurationReview()
        assertRadioTargets(CertificateUnlockRetention.FIFTEEN_MINUTES, checkSingleHeading = false)
    }

    @Test
    fun disabledSelectorExposesDisabledSemanticsAndEmitsNoCallbacks() {
        var fontScale by mutableStateOf(1f)
        val events = mutableListOf<CertificateUnlockRetention>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                JuntaFirmaTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        CertificateUnlockRetentionSelector(CertificateUnlockRetention.ONE_HOUR, false) {
                            events.add(it)
                        }
                    }
                }
            }
        }
        listOf(1f, 2f).forEach { scale ->
            rule.runOnIdle { fontScale = scale }
            rule.waitForIdle()
            choices.forEach { choice ->
                val node = option(choice)
                node.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
                node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                node.assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.Selected,
                        choice == CertificateUnlockRetention.ONE_HOUR,
                    ),
                )
                node.performScrollTo().performClick()
            }
        }
        assertTrue(events.isEmpty())
    }

    private fun enterDurationReview() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.certificate_password)
        option(CertificateUnlockRetention.ONE_DAY).assertDoesNotExist()
        rule.onNodeWithContentDescription(label).performScrollTo().performTextInput("synthetic")
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.onNodeWithContentDescription(label).assertDoesNotExist()
    }

    private fun assertRadioTargets(selected: CertificateUnlockRetention, checkSingleHeading: Boolean = true) {
        if (checkSingleHeading) {
            rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        }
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
                assertTrue(layouts.isNotEmpty())
                layouts.forEach { layout ->
                    val text = layout.layoutInput.text.text
                    assertEquals(scale, layout.layoutInput.density.fontScale, 0f)
                    assertTrue("Unbounded text width: $text", layout.layoutInput.constraints.hasBoundedWidth)
                    assertTrue("Soft wrap disabled: $text", layout.layoutInput.softWrap)
                    assertTrue("Expected at least one line: $text", layout.lineCount > 0)
                    assertEquals(
                        "Incomplete text coverage: $text",
                        text.length,
                        layout.getLineEnd(layout.lineCount - 1),
                    )
                    val maxRight = layout.size.width + layoutTolerancePx
                    val maxBottom = layout.size.height + layoutTolerancePx
                    for (line in 0 until layout.lineCount) {
                        assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
                        assertTrue("Clipped left: $text", layout.getLineLeft(line) >= -layoutTolerancePx)
                        assertTrue("Clipped right: $text", layout.getLineRight(line) <= maxRight)
                        assertTrue("Clipped top: $text", layout.getLineTop(line) >= -layoutTolerancePx)
                        assertTrue("Clipped bottom: $text", layout.getLineBottom(line) <= maxBottom)
                    }
                }
            }
        }
    }

    private fun option(choice: CertificateUnlockRetention) = rule.onNodeWithTag("certificate-retention-${choice.name}")
}

private fun certificateReference(uri: String, sha256: String) = StoredCertificateReference(
    uri = Uri.parse(uri),
    displayName = "cert.p12",
    mimeType = "application/x-pkcs12",
    size = 1024L,
    summary = null,
    selectedCertificateSha256 = sha256,
)
