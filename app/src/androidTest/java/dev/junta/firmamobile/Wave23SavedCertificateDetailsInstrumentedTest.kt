package dev.junta.firmamobile

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.SavedCertificatesUiState
import dev.junta.firmamobile.ui.savedCertificatesSection
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave23SavedCertificateDetailsInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun collapsedCardsExposeWarningsAndActionsAndExpansionFollowsOnlyTheId() {
        val previous = shell("settings get system font_scale").trim()
        check(previous == "null" || previous.toFloatOrNull()?.isFinite() == true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var originalScale = 1f
            scenario.onActivity { originalScale = it.resources.configuration.fontScale }
            var primary: Throwable? = null
            try {
                // Keep a real Activity alive while Android delivers the configuration change.
                shell("settings put system font_scale 2.0")
                assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0.01f)
                awaitFontScale(scenario, 2f)
                exerciseCards(scenario)
            } catch (failure: Throwable) {
                primary = failure
                throw failure
            } finally {
                try {
                    if (previous == "null") shell("settings delete system font_scale")
                    else shell("settings put system font_scale $previous")
                    val restored = shell("settings get system font_scale").trim()
                    if (previous == "null") assertEquals("null", restored)
                    else assertEquals(previous.toFloat(), restored.toFloat(), 0f)
                    awaitFontScale(scenario, previous.toFloatOrNull() ?: originalScale)
                } catch (failure: Throwable) {
                    if (primary == null) throw failure
                    if (primary !== failure) primary.addSuppressed(failure)
                }
            }
        }
    }

    private fun awaitFontScale(scenario: ActivityScenario<ComponentActivity>, expected: Float) {
        rule.waitUntil(timeoutMillis = 25_000L) {
            var ready = false
            scenario.onActivity { ready = kotlin.math.abs(it.resources.configuration.fontScale - expected) < 0.01f }
            ready
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun exerciseCards(scenario: ActivityScenario<ComponentActivity>) {
        val owner = "Certificado de representante de una organización"
        val file = StoredCertificateEntry("file", 1, StoredCertificateReference(
            Uri.parse("content://fixture/file"), "file.p12", "application/x-pkcs12", 100,
            CertificateSummary(owner, "Fixture CA", Instant.parse("2019-01-01T00:00:00Z"),
                Instant.parse("2020-01-01T00:00:00Z")),
        ))
        val key = StoredCertificateEntry("key", 1, null, StoredSigningKeyReference(
            1, "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
            StoredKeystoreLevel.TEE, "b".repeat(64), "Key owner",
        ))
        val entries = mutableStateOf(listOf(file, key))
        val active = mutableStateOf<StoredCertificateEntry?>(null)
        lateinit var activity: ComponentActivity
        scenario.onActivity {
            activity = it
            it.setContent {
                JuntaFirmaTheme {
                    val actions = SavedCertificatesActions(
                        SavedCertificatesUiState(entries.value, activeKey = active.value),
                        onAdd = {}, onSwitch = { active.value = it },
                        onRemove = { removed ->
                            entries.value = entries.value.filterNot { it.id == removed.id }
                            if (active.value == removed) active.value = null
                        },
                    )
                    CompositionLocalProvider(LocalSavedCertificates provides actions) {
                        Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                            savedCertificatesSection(CertificateUiState.NoCertificate())
                        }
                    }
                }
            }
        }
        run {
            assertTrue(activity.resources.configuration.fontScale >= 1.99f)
            assertDoubleFontScale(rule.onNodeWithTag("saved-certificates", useUnmergedTree = true))
            val collapsed = activity.getString(R.string.wave23_saved_details_collapsed)
            val expanded = activity.getString(R.string.wave23_saved_details_expanded)
            val warning = activity.getString(R.string.certificate_validity_expired)
            val hint = activity.getString(R.string.wave11_saved_cert_unavailable_details)
            val issuer = activity.getString(R.string.certificate_issuer, "Fixture CA")
            val hardware = activity.getString(R.string.keystore_key_tee)
            assertFits(rule.onNodeWithText(owner, useUnmergedTree = true), owner)
            assertFits(rule.onNodeWithText(warning, useUnmergedTree = true), warning)
            assertFits(rule.onNodeWithText(hint, useUnmergedTree = true), hint)
            rule.onNodeWithText(issuer, useUnmergedTree = true).assertDoesNotExist()
            rule.onNodeWithText(hardware, useUnmergedTree = true).assertDoesNotExist()

            val fileToggle = toggle("file")
            val keyToggle = toggle("key")
            assertState(fileToggle, collapsed)
            assertState(keyToggle, collapsed)
            fileToggle.performScrollTo().performClick()
            assertState(fileToggle, expanded)
            rule.onNodeWithTag("saved-details-content-file").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("saved-details-content-key").assertDoesNotExist()
            assertFits(rule.onNodeWithText(issuer, useUnmergedTree = true), issuer)
            keyToggle.performScrollTo().performClick()
            assertState(keyToggle, expanded)
            assertFits(rule.onNodeWithText(hardware, useUnmergedTree = true), hardware)

            val use = activity.getString(R.string.saved_certificate_use_named, "Key owner")
            val useText = activity.getString(R.string.saved_certificate_use)
            assertFits(rule.onNode(hasText(useText) and hasAnyAncestor(hasTestTag("saved-certificate-key")),
                useUnmergedTree = true), useText)
            rule.onNodeWithContentDescription(use).performScrollTo().assertIsEnabled().performClick()
            rule.onNodeWithContentDescription(use).assertIsNotEnabled()
            rule.onNodeWithTag("current-saved-certificate-key").assertExists()
            rule.runOnIdle { entries.value = entries.value.reversed() }
            assertState(keyToggle, expanded)
            assertState(fileToggle, expanded)

            val remove = activity.getString(R.string.saved_certificate_remove_named, "Key owner")
            rule.onNodeWithContentDescription(remove).performScrollTo().assertIsEnabled().performClick()
            assertDoubleFontScale(rule.onNode(isDialog(), useUnmergedTree = true))
            for (tag in listOf("certificate-removal-name", "certificate-removal-warning")) {
                val content = rule.onNode(
                    hasTestTag(tag) and hasAnyAncestor(isDialog()), useUnmergedTree = true,
                )
                assertDoubleFontScale(content)
                content.performScrollTo().assertIsDisplayed()
            }
            val confirm = rule.onNode(hasTestTag("confirm-key-deletion") and hasAnyAncestor(isDialog()))
            assertDoubleFontScale(confirm)
            confirm.assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNode(isDialog()).assertDoesNotExist()
            keyToggle.assertDoesNotExist()
            assertState(fileToggle, expanded)
            rule.runOnIdle { entries.value = entries.value + key }
            assertState(keyToggle, collapsed)
            fileToggle.performScrollTo().performClick()
            assertState(fileToggle, collapsed)
            rule.onNodeWithTag("saved-details-content-file").assertDoesNotExist()
            assertFits(rule.onNodeWithText(warning, useUnmergedTree = true), warning)
        }
    }

    private fun assertDoubleFontScale(node: SemanticsNodeInteraction) {
        val actual = node.fetchSemanticsNode().layoutInfo.density.fontScale
        assertTrue("Expected real 200% font scale, got $actual", actual >= 1.99f)
    }

    private fun toggle(id: String) = rule.onNodeWithTag("saved-details-toggle-$id")

    private fun assertState(node: SemanticsNodeInteraction, state: String) {
        node.performScrollTo().assertIsDisplayed().assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
        assertTrue(node.getUnclippedBoundsInRoot().height >= 48.dp)
    }

    private fun assertFits(node: SemanticsNodeInteraction, expected: String) {
        node.performScrollTo().assertIsDisplayed()
        assertDoubleFontScale(node)
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue(results.isNotEmpty())
        results.forEach {
            assertFalse(
                "Text overflow: $expected (width=${it.didOverflowWidth}, height=${it.didOverflowHeight})",
                it.hasVisualOverflow,
            )
            assertEquals(expected.length, it.getLineEnd(it.lineCount - 1))
        }
    }
}
