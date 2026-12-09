package dev.junta.firmamobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.ActualDocumentMetadata
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SensitiveSigningCopyObserver
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
class ConsentFontScaleTest {
    @get:Rule val rule = createComposeRule()

    @Test fun portalSigningKeepsOriginOperationAndActionsReachable() {
        val events = mutableListOf<String>()
        val state = SigningUiState.AwaitingConfirmation(
            requestId = UUID.randomUUID(),
            siteHost = HOST,
            profileName = "Junta de Andalucía",
            compatibilityStatus = CompatibilityStatus.VERIFIED_E2E,
            safeDescription = "Autenticación con certificado",
            format = "CAdES",
            algorithm = "SHA256withRSA",
            certificateOwner = OWNER,
            requiresLegacySha1Warning = false,
        )
        show {
            SigningConfirmationDialog(state, { events += "sign" }, { events += "cancel" })
        }
        checkReview("signing-confirmation-confirm", "signing-confirmation-cancel", listOf(
            text(R.string.signing_confirmation_title),
            text(R.string.signing_site, state.siteHost),
            text(R.string.signing_operation, state.safeDescription),
            text(R.string.signing_certificate, OWNER),
        ), events, detailsToggle = "signing-technical-details-toggle",
            detailTexts = listOf(text(R.string.signing_service, state.profileName)))
    }

    @Test fun nativeSigningKeepsOriginAndBatchSummaryReachable() {
        val events = mutableListOf<String>()
        val prompt = AfirmaConsentPrompt(
            UUID.randomUUID(),
            AfirmaConsentDetails("https://$HOST", "https://firma.example.invalid",
                "batch", "CAdES", "SHA256withRSA", 128, "a".repeat(64), batchItems = 12),
            AfirmaConsentPhase.REVIEW, OWNER, null,
        )
        show {
            NativeAfirmaConsentDialog(prompt, { events += "sign" }, {}, { events += "cancel" }, {})
        }
        checkReview("native-afirma-confirm", "native-afirma-cancel", listOf(
            HOST, OWNER, text(R.string.native_multiphase_count, 12),
        ), events, detailsToggle = "native-afirma-details-toggle", detailTexts = listOf("https://$HOST"))
    }

    @Test fun localSigningKeepsFilenameAndActionsReachable() {
        val events = mutableListOf<String>()
        val name = "Solicitud-de-protección-internacional-y-documentación-adicional-2026.pdf"
        val document = ActualDocumentMetadata(128, ByteArray(32), SensitiveSigningCopyObserver {})
        try {
            val state = LocalFileSigningState.Review(1L, name, document, OWNER)
            show {
                localFileSigningDialog(state, false, { events += "sign" }, {}, { events += "cancel" })
            }
            checkReview("local-signing-confirm", "local-signing-cancel", listOf(
                text(R.string.local_signing_name, name), text(R.string.signing_certificate, OWNER),
            ), events)
        } finally {
            document.close()
        }
    }

    @Test fun localPdfReviewKeepsScopeAndDetachedFormatReachable() {
        val document = ActualDocumentMetadata(128, ByteArray(32), SensitiveSigningCopyObserver {})
        val preview = PdfPreviewSource.copyOf("%PDF-1.7\n".encodeToByteArray(), 512 * 1024)
        try {
            val state = LocalFileSigningState.Review(1L, "input.pdf", document, OWNER, preview)
            show { localFileSigningDialog(state, false, {}, {}, {}) }
            rule.onNodeWithText(text(R.string.local_signing_scope)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(text(R.string.ux_w11_02_pdf_format)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("pdf-preview-show").assertExists()
        } finally {
            preview.close()
            document.close()
        }
    }

    @Test fun certificateApprovalKeepsServerAndBothActionsReachable() {
        val events = mutableListOf<String>()
        val prompt = InteractiveClientAuthPrompt(UUID.randomUUID(), HOST, "https://$HOST", OWNER, null)
        show {
            InteractiveClientAuthDialog(prompt, { events += "sign" }, {}, { events += "cancel" })
        }
        checkReview("interactive-client-auth-confirm", "interactive-client-auth-cancel", listOf(
            text(R.string.interactive_tls_server, prompt.server), text(R.string.interactive_tls_operation),
        ), events, detailsToggle = "interactive-client-auth-details-toggle",
            detailTexts = listOf(text(R.string.interactive_tls_page, prompt.pageOrigin)))
    }

    @Test fun inPlaceCertificateApprovalKeepsActionsReachable() {
        val events = mutableListOf<String>()
        show {
            ClientAuthConfirmationDialog(
                "Administración de prueba", HOST,
                ClientAuthConsentIdentity(OWNER, FIXTURE_CERTIFICATE_FINGERPRINT),
                ClientAuthDialogActions({ events += "sign" }, {}, { events += "cancel" }),
            )
        }
        checkReview("client-auth-confirmation-continue", "client-auth-confirmation-cancel", listOf(
            HOST, OWNER,
        ), events, substring = true)
    }

    private fun text(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun show(content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 2f)) {
                JuntaFirmaTheme { content() }
            }
        }
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
        rule.waitForIdle()
    }

    private fun checkReview(
        confirmTag: String,
        cancelTag: String,
        reviewTexts: List<String>,
        events: List<String>,
        substring: Boolean = false,
        detailsToggle: String? = null,
        detailTexts: List<String> = emptyList(),
    ) {
        val confirm = rule.onNodeWithTag(confirmTag).assertIsDisplayed().assertIsEnabled().assertHasClickAction()
        val cancel = rule.onNodeWithTag(cancelTag).assertIsDisplayed().assertIsEnabled().assertHasClickAction()
        fun checkTexts(texts: List<String>) {
            // Expanding details may resize/recenter the dialog. Within each layout,
            // scrolling must never move or hide the action footer.
            confirm.assertIsDisplayed().assertIsEnabled()
            cancel.assertIsDisplayed().assertIsEnabled()
            val confirmBounds = confirm.getUnclippedBoundsInRoot()
            val cancelBounds = cancel.getUnclippedBoundsInRoot()
            assertTrue(confirmBounds.bottom - confirmBounds.top >= 48.dp && confirmBounds.right - confirmBounds.left >= 48.dp)
            assertTrue(cancelBounds.bottom - cancelBounds.top >= 48.dp && cancelBounds.right - cancelBounds.left >= 48.dp)
            assertTrue(confirmBounds.bottom <= cancelBounds.top)
            for (reviewText in texts) {
                val node = rule.onNodeWithText(reviewText, substring = substring)
                node.performScrollTo().assertIsDisplayed()
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue(bounds.right - bounds.left <= 320.dp)
                confirm.assertIsDisplayed()
                cancel.assertIsDisplayed()
                assertEquals(confirmBounds, confirm.getUnclippedBoundsInRoot())
                assertEquals(cancelBounds, cancel.getUnclippedBoundsInRoot())
            }
        }
        checkTexts(reviewTexts)
        if (detailsToggle != null) {
            rule.onNodeWithTag(detailsToggle).performScrollTo().assertIsDisplayed().performClick()
            checkTexts(detailTexts)
        }
        rule.runOnIdle { assertTrue(events.isEmpty()) }
        confirm.performClick()
        cancel.performClick()
        rule.runOnIdle { assertEquals(listOf("sign", "cancel"), events) }
    }

    private companion object {
        const val HOST = "sede-electronica-documentacion-administrativa.example.invalid"
        const val OWNER = "María de los Ángeles Fernández-García"
    }
}

// SHA-256 of bundled fnmt_ac_componentes_informaticos.cer (DER); no key is used by this fixture.
private const val FIXTURE_CERTIFICATE_FINGERPRINT = "8DhCHwfyDWOiDTaR5aF4q4RZ6+VwwWR7dpBVTvI4dqs="
