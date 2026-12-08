package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificateUnlockRetentionSelectorTest {
    @get:Rule val rule = createComposeRule()

    @Test fun normalScaleHasAccessibleRadioTargets() = verifyChoices(1f)

    @Test fun doubleScaleStacksAccessibleRadioTargets() = verifyChoices(2f)

    private fun verifyChoices(scale: Float) {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                JuntaFirmaTheme {
                    var selected by remember { mutableStateOf(CertificateUnlockRetention.FIFTEEN_MINUTES) }
                    CertificateUnlockRetentionSelector(selected, true) { selected = it }
                }
            }
        }
        val bounds = CertificateUnlockRetention.entries.map { option ->
            val node = rule.onNodeWithTag("certificate-retention-${option.name}").assertIsDisplayed()
            node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            node.getUnclippedBoundsInRoot().also {
                assertTrue(it.height >= 48.dp && it.width >= 48.dp)
            }
        }
        if (scale == 2f) {
            assertTrue(bounds.zipWithNext().all { (first, second) -> first.bottom <= second.top })
        }
        val hour = rule.onNodeWithTag("certificate-retention-ONE_HOUR")
        hour.performClick()
        hour.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithTag("certificate-retention-FIFTEEN_MINUTES")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun disabledChoicesAreNotActionableAtDoubleScale() {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                JuntaFirmaTheme {
                    CertificateUnlockRetentionSelector(CertificateUnlockRetention.ONE_HOUR, false) {
                        error("Disabled selection must not change")
                    }
                }
            }
        }
        CertificateUnlockRetention.entries.forEach {
            rule.onNodeWithTag("certificate-retention-${it.name}").assertIsNotEnabled()
        }
    }
}
