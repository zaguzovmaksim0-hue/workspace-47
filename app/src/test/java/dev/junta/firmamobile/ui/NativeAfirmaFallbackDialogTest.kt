package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class NativeAfirmaFallbackDialogTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()
    private var prompt by mutableStateOf(AfirmaFallbackPrompt(UUID.randomUUID(), invalid = true))

    @Test
    fun incompleteRequestShowsItsReasonAndOnlyClosesThePrompt() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = true, reason = "missing_storage_url")
        show()
        rule.onNodeWithText(text(R.string.native_afirma_invalid)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_reason, "missing_storage_url")).assertCountEquals(0)
        rule.onNodeWithText(text(R.string.wave13_afirma_show_details)).performClick()
        rule.onNodeWithText(text(R.string.native_afirma_reason, "missing_storage_url")).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(0)
        rule.onNodeWithText(text(R.string.native_afirma_close)).performClick()
        assertEquals(listOf("close"), events)
    }

    @Test
    fun unsupportedRequestOffersOnlyTheSeparateOfficialApp() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false)
        show()
        rule.onNodeWithText(text(R.string.native_afirma_unsupported)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.native_afirma_official)).performClick()
        assertEquals(listOf("official"), events)
    }

    @Test
    fun fallbackNeverOffersToSwitchTheCurrentBrowserMode() {
        for (invalid in listOf(false, true)) {
            events.clear()
            prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = invalid)
            if (!invalid) show()
            rule.onAllNodesWithText("Modo específico del portal").assertCountEquals(0)
            rule.onAllNodesWithText(text(R.string.native_afirma_reason, "").trim(), substring = true).assertCountEquals(0)
            rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(if (invalid) 0 else 1)
            rule.onNodeWithText(text(R.string.native_afirma_close)).performClick()
            assertEquals(listOf("close"), events)
        }
    }

    @Test
    fun desktopWebsocketRefusalExplainsTheUnsupportedProtocolWithoutRawCode() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = "desktop_websocket_not_implemented")
        show()
        rule.onNodeWithText(text(R.string.external_afirma_websocket_unsupported)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_unsupported)).assertCountEquals(0)
        rule.onAllNodesWithText(text(R.string.native_afirma_reason, prompt.reason!!)).assertCountEquals(0)
        assertEquals(emptyList<String>(), events)
        rule.onNodeWithText(text(R.string.native_afirma_close)).performClick()
        assertEquals(listOf("close"), events)
    }

    @Test
    fun similarlyNamedUnknownReasonKeepsTheGenericDiagnostic() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = "desktop_websocket_not_implemented_extra")
        show()
        rule.onNodeWithText(text(R.string.native_afirma_unsupported)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_reason, prompt.reason!!)).assertCountEquals(0)
        rule.onNodeWithText(text(R.string.wave13_afirma_show_details)).performClick()
        rule.onNodeWithText(text(R.string.native_afirma_reason, prompt.reason!!)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.external_afirma_websocket_unsupported)).assertCountEquals(0)
    }

    @Test
    fun invalidRequestKeepsItsErrorEvenIfAnUnsupportedReasonIsSupplied() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = true, reason = "desktop_websocket_not_implemented")
        show()
        rule.onNodeWithText(text(R.string.native_afirma_invalid)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.external_afirma_websocket_unsupported)).assertCountEquals(0)
        rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(0)
    }

    @Test fun signAndSaveRefusalExplainsNoDocumentWasSignedOrSaved() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = "signandsave_not_implemented")
        show()
        rule.onNodeWithText(text(R.string.external_afirma_signandsave_unsupported)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_reason, prompt.reason!!)).assertCountEquals(0)
        assertEquals(dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.SIGN_AND_SAVE_UNSUPPORTED,
            dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.unsupported(prompt.reason!!))
    }

    @Test
    fun preparationFailureTakesPriorityAndNeverOffersOfficialAppForInvalidRequest() {
        prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = true, reason = "native_operation_unavailable")
        show()
        rule.onNodeWithText(text(R.string.wave15_afirma_prepare_title)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.wave15_afirma_prepare_retry)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.native_afirma_invalid)).assertCountEquals(0)
        rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(0)
        rule.onAllNodesWithText(text(R.string.native_afirma_reason, prompt.reason!!)).assertCountEquals(0)
    }

    @Test
    fun tableDrivenReasonAndValidityMatrix() {
        val cases = listOf(
            Triple(null, R.string.native_afirma_unsupported, R.string.native_afirma_invalid),
            Triple("unknown_reason", R.string.native_afirma_unsupported, R.string.native_afirma_invalid),
            Triple("desktop_websocket_not_implemented", R.string.external_afirma_websocket_unsupported, R.string.native_afirma_invalid),
            Triple("signandsave_not_implemented", R.string.external_afirma_signandsave_unsupported, R.string.native_afirma_invalid),
            Triple("native_operation_unavailable", R.string.wave15_afirma_prepare_retry, R.string.wave15_afirma_prepare_retry),
        )
        show()
        for (invalid in listOf(false, true)) {
            for ((reason, supportedMessage, invalidMessage) in cases) {
                val next = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = invalid, reason = reason)
                val expected = if (invalid) invalidMessage else supportedMessage
                assertEquals(expected, nativeAfirmaFallbackMessageResource(next))
                rule.runOnIdle { prompt = next }
                rule.onNodeWithText(text(expected)).assertIsDisplayed()
                rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(if (invalid) 0 else 1)
                reason?.let {
                    rule.onAllNodesWithText(text(R.string.native_afirma_reason, it)).assertCountEquals(0)
                }
            }
        }
    }

    @Test
    fun practicalActionHierarchyRequiresExplicitClickForEveryCategory() {
        val reasons = listOf(
            null, "unknown_reason", "protocol_version", "desktop_websocket_not_implemented",
            "signandsave_not_implemented", "native_operation_unavailable",
        )
        show()
        for (reason in reasons) {
            for (invalid in listOf(false, true)) {
                rule.runOnIdle {
                    events.clear()
                    prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = invalid, reason = reason)
                }
                val closeFirst = invalid || reason == "native_operation_unavailable"
                val primary = rule.onNodeWithTag("wave23-fallback-primary")
                    .assertTextEquals(text(if (closeFirst) R.string.native_afirma_close else R.string.native_afirma_official))
                    .assertIsDisplayed()
                val secondary = rule.onNodeWithTag("wave23-fallback-secondary")
                if (invalid) {
                    secondary.assertDoesNotExist()
                } else {
                    secondary.assertTextEquals(text(if (closeFirst) R.string.native_afirma_official else R.string.native_afirma_close))
                        .assertIsDisplayed()
                }
                rule.runOnIdle { assertEquals(emptyList<String>(), events) }
                primary.performClick()
                rule.runOnIdle { assertEquals(listOf(if (closeFirst) "close" else "official"), events) }
                if (!invalid) {
                    secondary.performClick()
                    rule.runOnIdle {
                        assertEquals(if (closeFirst) listOf("close", "official") else listOf("official", "close"), events)
                    }
                }
            }
        }
    }

    private val categoryCases = mapOf(
        R.string.wave16_afirma_fallback_operation to listOf(
            "operation_not_implemented",
            "external_save_not_implemented",
            "cosign_or_countersign",
            "interactive_file_selection_required",
            "remote_data",
            "recursive_retrieval",
            "incomplete_indirect_envelope",
        ),
        R.string.wave16_afirma_fallback_format to listOf(
            "signature_format",
            "remote_signature_format",
            "local_xml_encoding_not_implemented",
            "unsafe_auto_xml",
            "local_cosign_format_not_implemented",
            "local_countersign_format_not_implemented",
        ),
        R.string.wave16_afirma_fallback_facturae to listOf(
            "facturae_not_implemented",
        ),
        R.string.wave16_afirma_fallback_certificate to listOf(
            "certificate_filter_not_implemented",
            "sticky_certificate_constraint",
        ),
        R.string.wave16_afirma_fallback_parameters to listOf(
            "unknown_parameter",
            "indirect_data_or_cipher_or_keystore_variant",
            "protocol_version",
            "minimum_client_or_key_constraint",
            "cipher_parameter",
            "cipher_algorithm",
            "external_consent_suppression_not_allowed",
            "batch_properties_must_be_in_descriptor",
            "local_batch_visible_placement_not_approved",
            "xades_constraint_not_implemented",
            "pdf_signature_property_not_implemented",
            "countersign_target_not_supported",
            "local_countersign_named_targets_not_implemented",
            "signature_algorithm",
            "signature_property_not_implemented",
            "signature_policy_not_supported",
            "cades_policy_parameters_not_supported",
            "precalculated_hash_operation",
            "precalculated_hash_algorithm",
            "precalculated_hash_algorithm_mismatch",
            "signature_mode",
            "countersign_packaging_change_not_implemented",
            "cosign_packaging_change_not_implemented",
        ),
    )

    @Test
    fun exactParserCategoriesAndInvalidRequests() {
        for ((resource, reasons) in categoryCases) {
            for (reason in reasons) {
                val request = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = false, reason = reason)
                assertEquals(reason, resource, nativeAfirmaFallbackMessageResource(request))
                assertEquals(reason, R.string.native_afirma_invalid,
                    nativeAfirmaFallbackMessageResource(request.copy(invalid = true)))
                assertEquals(reason, R.string.native_afirma_unsupported,
                    nativeAfirmaFallbackMessageResource(request.copy(reason = "${reason}_extra")))
            }
        }
    }

    @Test
    fun categoriesKeepActionsAndTechnicalDetailsReachableAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        show(fontScale = 2f)
        for ((resource, reasons) in categoryCases) {
            val reason = reasons.first()
            for (invalid in listOf(false, true)) {
                rule.runOnIdle {
                    prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = invalid, reason = reason)
                }
                val expected = if (invalid) R.string.native_afirma_invalid else resource
                rule.onNodeWithText(text(expected)).performScrollTo().assertIsDisplayed()
                rule.onAllNodesWithText(text(R.string.native_afirma_reason, reason)).assertCountEquals(0)
                rule.onNodeWithText(text(R.string.wave13_afirma_show_details)).performScrollTo().performClick()
                rule.onNodeWithText(text(R.string.native_afirma_reason, reason)).performScrollTo().assertIsDisplayed()
                rule.onNodeWithText(text(R.string.native_afirma_close)).assertIsDisplayed()
                if (invalid) {
                    rule.onAllNodesWithText(text(R.string.native_afirma_official)).assertCountEquals(0)
                } else {
                    rule.onNodeWithText(text(R.string.native_afirma_official)).assertIsDisplayed()
                }
            }
        }
        rule.onNodeWithText(text(R.string.native_afirma_close)).performClick()
        assertEquals(listOf("close"), events)
    }

    private fun show(fontScale: Float? = null) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                JuntaFirmaTheme {
                    NativeAfirmaFallbackDialog(
                        prompt = prompt,
                        onClose = { events += "close" },
                        onOpenOfficial = { events += "official" },
                    )
                }
            }
        }
    }

    private fun text(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
}
