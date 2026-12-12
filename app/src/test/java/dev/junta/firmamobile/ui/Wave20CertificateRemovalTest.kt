package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.KeystoreSigningKeyImporter
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave20CertificateRemovalTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun seededCatalogueChoicesAlwaysTargetTheExactRecordAndConsumeOnlyOneDecision() {
        val random = Random(2001)
        val samples = List(100) { index ->
            val name = if (index % 3 == 0) "Certificado de representante ".repeat(7).trim()
                else "Certificado ${random.nextInt(1000)}"
            val withKey = random.nextBoolean()
            val target = entry("target-$index", name, withKey)
            val other = entry("other-$index", if (index % 2 == 0) name else "Otro certificado", !withKey)
            Sample(name, target, other, random.nextBoolean())
        }
        val current = mutableStateOf(samples.first())
        val removed = mutableListOf<String>()
        rule.setContent {
            val sample = current.value
            val entries = if (sample.reverse) listOf(sample.other, sample.target)
                else listOf(sample.target, sample.other)
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(entries),
                onAdd = {}, onSwitch = {}, onRemove = { removed += it.id },
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                JuntaFirmaTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        savedCertificatesSection(CertificateUiState.NoCertificate())
                    }
                }
            }
        }
        val expected = mutableListOf<String>()
        for (sample in samples) {
            rule.runOnIdle { current.value = sample }
            openRemoval(sample)
            val confirmAfterCancel = clickAction("confirm-key-deletion")
            val cancel = clickAction("cancel-key-deletion")
            rule.runOnUiThread { cancel(); confirmAfterCancel(); cancel() }
            rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
            rule.runOnIdle { assertEquals(expected, removed) }

            openRemoval(sample)
            val confirm = clickAction("confirm-key-deletion")
            val cancelAfterConfirm = clickAction("cancel-key-deletion")
            rule.runOnUiThread { confirm(); confirm(); cancelAfterConfirm() }
            expected += sample.target.id
            rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
            rule.runOnIdle { assertEquals(expected, removed) }
        }
    }

    @Test
    fun repeatedNamesHaveDistinctActionsAndRemovalConfirmationFollowsTheVisibleChoice() {
        val first = entry("first", "Persona", withKey = false)
        val second = entry("second", "Persona", withKey = false)
        val entries = mutableStateOf(listOf(first, second))
        val calls = mutableListOf<String>()
        rule.setContent {
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(entries.value),
                onAdd = {}, onSwitch = { calls += "use:" + it.id }, onRemove = { calls += "remove:" + it.id },
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                JuntaFirmaTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        savedCertificatesSection(CertificateUiState.NoCertificate())
                    }
                }
            }
        }
        val name = label(R.string.saved_certificate_choice_number, "Persona", 2, 2)
        rule.onNode(hasContentDescription(label(R.string.saved_certificate_use_named, name)))
            .performScrollTo().performClick()
        val remove = hasContentDescription(label(R.string.saved_certificate_remove_named, name))
        rule.onNode(remove).performScrollTo().performClick()
        rule.onNodeWithTag("certificate-removal-name").assertTextEquals(name)
        rule.runOnIdle { entries.value = listOf(second, first) }
        rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
        rule.onNode(remove).performScrollTo().performClick()
        rule.onNodeWithTag("certificate-removal-name").assertTextEquals(name)
        rule.onNodeWithTag("confirm-key-deletion").performClick()
        rule.runOnIdle { assertEquals(listOf("use:second", "remove:first"), calls) }
    }

    @Test
    fun deletionConfirmationSurvivesRestorationOnlyForMatchingRevision() {
        val restoration = StateRestorationTester(rule)
        val initial = entry("target-rev", "Certificado", withKey = false)
        val current = mutableStateOf(initial)
        restoration.setContent {
            val actions = SavedCertificatesActions(
                SavedCertificatesUiState(listOf(current.value)),
                onAdd = {}, onSwitch = {}, onRemove = {},
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                JuntaFirmaTheme { savedCertificatesSection(CertificateUiState.NoCertificate()) }
            }
        }
        rule.onNode(
            hasContentDescription(label(R.string.saved_certificate_remove_named, "Certificado")) and
                hasAnyAncestor(hasTestTag("saved-certificate-${initial.id}")),
        ).performClick()
        rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed()

        rule.runOnIdle { current.value = initial.copy(revision = initial.revision + 1) }
        rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()

        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun longNameAndBothWarningsFitAt320dpAndDoubleFontScaleWithReachableButtons() {
        val withKey = mutableStateOf(false)
        val visible = mutableStateOf(true)
        val name = "Certificado de representante de una organización ".repeat(5).trim()
        var confirmed = 0
        var cancelled = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    if (visible.value) {
                        savedCertificateKeyDeletionDialog(
                            onConfirm = { confirmed++; visible.value = false },
                            onDismiss = { cancelled++; visible.value = false },
                            certificateName = name,
                            withKey = withKey.value,
                        )
                    }
                }
            }
        }
        for (key in listOf(false, true)) {
            rule.runOnIdle { withKey.value = key; visible.value = true }
            assertTextFits("certificate-removal-name", name)
            assertTextFits("certificate-removal-warning", warning(key))
            val cancel = rule.onNodeWithTag("cancel-key-deletion").assertIsDisplayed().assertIsEnabled()
            val confirm = rule.onNodeWithTag("confirm-key-deletion").assertIsDisplayed().assertIsEnabled()
            if (key) confirm.performClick() else cancel.performClick()
            rule.onNodeWithTag("confirm-key-deletion").assertDoesNotExist()
        }
        rule.runOnIdle {
            assertEquals(1, confirmed)
            assertEquals(1, cancelled)
        }
    }

    private fun openRemoval(sample: Sample) {
        val other = sample.other.signingKey?.displayName ?: checkNotNull(sample.other.reference).displayName
        val name = if (sample.name == other) {
            label(R.string.saved_certificate_choice_number, sample.name, if (sample.reverse) 2 else 1, 2)
        } else sample.name
        rule.onNode(
            hasContentDescription(label(R.string.saved_certificate_remove_named, name)) and
                hasAnyAncestor(hasTestTag("saved-certificate-${sample.target.id}")),
        ).performScrollTo().performClick()
        rule.onNodeWithTag("certificate-removal-name").assertTextEquals(name)
        rule.onNodeWithTag("certificate-removal-warning").assertTextEquals(warning(sample.target.signingKey != null))
    }

    private fun clickAction(tag: String): () -> Boolean =
        requireNotNull(rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

    private fun assertTextFits(tag: String, expected: String) {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().assertTextEquals(expected)
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue(results.isNotEmpty())
        results.forEach {
            assertFalse("Clipped: $tag", it.hasVisualOverflow)
            assertEquals(expected.length, it.getLineEnd(it.lineCount - 1))
        }
    }

    private fun warning(withKey: Boolean) = label(
        if (withKey) R.string.wave20_cert_removal_key_warning else R.string.wave20_cert_removal_record_warning,
    )

    private fun label(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun entry(id: String, name: String, withKey: Boolean) = StoredCertificateEntry(
        id = id, revision = 1,
        reference = if (withKey) null else StoredCertificateReference(
            Uri.parse("content://fixture/$id"), name, "application/x-pkcs12", 100, null,
        ),
        signingKey = if (!withKey) null else StoredSigningKeyReference(
            1, KeystoreSigningKeyImporter.ALIAS_PREFIX + id.hashCode().toUInt().toString(16).padStart(32, '0'),
            StoredKeystoreLevel.TEE, "b".repeat(64), name,
        ),
    )

    private data class Sample(
        val name: String,
        val target: StoredCertificateEntry,
        val other: StoredCertificateEntry,
        val reverse: Boolean,
    )
}
