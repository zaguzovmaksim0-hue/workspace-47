package dev.junta.firmamobile

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.ui.CertificateEntryChoiceActions
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalCertificateEntryChoice
import dev.junta.firmamobile.ui.Wave12CertificateChoicePresentation
import dev.junta.firmamobile.ui.certificateEntryChooser
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.labelRes
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave19CertificateChoiceGuidanceInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun narrowChooserAtNormalScale() = verifyChooser(1f)

    @Test fun narrowChooserAtDoubleScale() = verifyChooser(2f)

    private fun verifyChooser(fontScale: Float) {
        val now = Instant.now()
        val choices = listOf(
            CertificateEntryChoice(1, CertificateSummary("Same holder", "Fixture issuer",
                now.minusSeconds(86400L * 800), now.minusSeconds(86400L * 2)), "old"),
            CertificateEntryChoice(2, CertificateSummary("Same holder", "Fixture issuer",
                now.minusSeconds(86400L * 30), now.plusSeconds(86400L * 365)), "new"),
        )
        val reference = StoredCertificateReference(
            Uri.parse("content://fixture/several"), "several.p12", "application/x-pkcs12", null, null,
        )
        val selected = mutableListOf<CertificateEntryChoice>()
        var cancels = 0
        val actions = mutableStateOf<CertificateEntryChoiceActions?>(
            CertificateEntryChoiceActions({ selected += it }, { cancels++ }),
        )
        withWave14Content({
            CompositionLocalProvider(
                LocalCertificateEntryChoice provides actions.value,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    certificateEntryChooser(CertificateUiState.Locked(reference, null, null, choices = choices))
                }
            }
        }) { activity ->
            fun show(text: String) = checkText(rule.onNodeWithText(text, useUnmergedTree = true))
            show(activity.getString(R.string.certificate_entry_choose_title, "several.p12"))
            show(activity.getString(R.string.wave19_choice_count, 2))
            show(activity.getString(R.string.wave19_choice_guidance))
            val rows = Wave12CertificateChoicePresentation(
                effectiveHomeLocale(activity.resources.configuration), ZoneId.systemDefault(),
            ).rows(choices, now)
            rows.forEach { row ->
                val inside = hasAnyAncestor(hasTestTag("certificate-entry-${row.choice.number}"))
                checkText(rule.onNode(hasText("Same holder") and inside, useUnmergedTree = true))
                val issuer = activity.getString(R.string.certificate_issuer, "Fixture issuer")
                checkText(rule.onNode(hasText(issuer) and inside, useUnmergedTree = true))
                show(activity.getString(R.string.wave12_choice_entry_number, row.choice.number))
                show(activity.getString(R.string.certificate_valid_from, row.from))
                show(activity.getString(R.string.certificate_valid_until, row.until))
                show(activity.getString(row.status.labelRes()))
                rule.onNodeWithTag("certificate-entry-${row.choice.number}").assertIsEnabled()
            }
            show(activity.getString(R.string.wave19_choice_expired_hint))
            assertEquals(CertificateValidityStatus.EXPIRED, rows[0].status)
            assertEquals(CertificateValidityStatus.VALID, rows[1].status)
            rule.onNodeWithTag("certificate-entry-2").performScrollTo().performClick()
            show(activity.getString(R.string.certificate_entry_cancel))
            val cancel = rule.onNodeWithText(activity.getString(R.string.certificate_entry_cancel))
            cancel.performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
            rule.runOnIdle {
                assertSame(choices[1], selected.single())
                assertEquals(1, cancels)
                actions.value = null
            }
            cancel.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
            cancel.performTouchInput { click() }
            rule.onNodeWithTag("certificate-entry-2").assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(1, cancels)
                assertEquals(1, selected.size)
            }
        }
    }

    private fun checkText(node: SemanticsNodeInteraction) {
        node.performScrollTo().assertIsDisplayed()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        val layouts = mutableListOf<TextLayoutResult>()
        rule.runOnIdle { assertTrue(action(layouts)) }
        val layout = layouts.single()
        assertFalse("Text overflow: " + layout.layoutInput.text, layout.hasVisualOverflow)
    }
}
