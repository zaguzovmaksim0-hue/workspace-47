package dev.junta.firmamobile.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowStatus
import dev.junta.firmamobile.certificate.radar.RecognizedCertificateIssuer
import dev.junta.firmamobile.diagnostics.AfirmaHandlerState
import dev.junta.firmamobile.diagnostics.AppHealthCheckInput
import dev.junta.firmamobile.diagnostics.CertificateHealthInput
import dev.junta.firmamobile.diagnostics.HealthCheckId
import dev.junta.firmamobile.diagnostics.NotificationHealthState
import dev.junta.firmamobile.diagnostics.ReviewPromptState
import dev.junta.firmamobile.diagnostics.ReviewSuppressionReason
import dev.junta.firmamobile.diagnostics.ShareSolutionCopy
import dev.junta.firmamobile.diagnostics.SystemClockHealthInput
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.signing.ActualDocumentMetadata
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SensitiveSigningCopyObserver
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.polish.CryptoStampOverlayTestTags
import dev.junta.firmamobile.ui.stamp.PdfStampPlacementState
import dev.junta.firmamobile.ui.stamp.PdfStampPreviewInfo
import dev.junta.firmamobile.ui.stamp.PdfStampSheetCallbacks
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = [35], qualifiers = "es-rES-w360dp-h640dp-mdpi")
class Wave1SigningAndDiagnosticsWiringTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun detachedCmsPdfReviewHidesVisibleStampButton() {
        val preview = PdfPreviewSource.copyOf("%PDF-1.4\n".toByteArray(), maxBytes = 1024)
        ActualDocumentMetadata(256, ByteArray(32), SensitiveSigningCopyObserver {}).use { document ->
            val review = LocalFileSigningState.Review(1L, "solicitud.pdf", document, "Ana López", preview)
            rule.setContent {
                JuntaFirmaTheme {
                    localFileSigningDialog(
                        state = review,
                        pickerPending = false,
                        actions = LocalSigningDialogActions(
                            confirm = {},
                            choose = {},
                            close = {},
                        ),
                    )
                }
            }
            rule.onNodeWithTag("local-signing-name").assertIsDisplayed()
            rule.onNodeWithTag("local-signing-stamp-button").assertDoesNotExist()
            rule.onNodeWithTag("pdf-stamp-placement-sheet").assertDoesNotExist()
        }
    }

    @Test
    fun stampSheetHostRejectsBlankDocumentDigest() {
        val preview = PdfPreviewSource.copyOf("%PDF-1.4\n".toByteArray(), maxBytes = 1024)
        val placement = PdfStampPlacementState.initial(
            PdfStampPreviewInfo("Ana López", "solicitud.pdf", "2026-04-10"),
        )
        rule.setContent {
            JuntaFirmaTheme {
                LocalPdfStampSheetHost(
                    documentDigest = "   ",
                    previewSource = preview,
                    placement = placement,
                    callbacks = PdfStampSheetCallbacks(
                        onStateChange = {},
                        onConfirm = { _, _ -> },
                        onCancel = {},
                    ),
                )
            }
        }
        rule.onNodeWithTag("pdf-stamp-placement-sheet").assertDoesNotExist()
    }

    @Test
    fun savedStateRendersCryptoStampOverlayAndReceiptPdfAction() {
        val destination = LocalSigningDestination("content://provider/contrato.pdf.csig", "contrato.pdf.csig")
        val snapshot = LocalSigningReceiptSnapshot(
            documentName = "contrato.pdf",
            sha256Hex = "a".repeat(64),
            signerCommonName = "Ana López",
            issuerName = "CN=AC FNMT Usuarios, O=FNMT-RCM",
            certificateSerialHex = "1a2b3c",
            signedAt = Instant.parse("2026-04-10T10:00:00Z"),
        )
        var receiptClicks = 0
        rule.setContent {
            JuntaFirmaTheme {
                localFileSigningDialog(
                    state = LocalFileSigningState.Saved(destination),
                    pickerPending = false,
                    actions = LocalSigningDialogActions(
                        confirm = {},
                        choose = {},
                        close = {},
                        extras = LocalSigningExtras(
                            receiptSnapshot = snapshot,
                            onGenerateReceiptPdf = { receiptClicks++ },
                        ),
                    ),
                )
            }
        }
        rule.onNodeWithTag(CryptoStampOverlayTestTags.CARD).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("local-signing-receipt-pdf").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, receiptClicks) }
    }

    @Test
    fun receiptBuilderAndPdfShareIntentUseValidFormatterAndMimeType() {
        val destination = LocalSigningDestination("content://provider/doc.csig", "doc.csig")
        val fixedNow = Instant.parse("2026-04-10T10:00:00Z")
        val snapshot = LocalSigningReceiptSnapshot(
            documentName = "doc.pdf",
            sha256Hex = "ab".repeat(32),
            signerCommonName = "Ana López",
            signedAt = fixedNow,
        )
        val data = checkNotNull(buildLocalSigningReceiptData(snapshot, destination))
        assertEquals("Justificante_doc_2026-04-10.pdf", SigningReceiptFormatter.buildSafeFileName(data))
        assertEquals("AB".repeat(32), data.sha256Hex)
        assertEquals(fixedNow.toString(), data.signedAtUtcIso)

        val launcher = RecordingContext()
        val uri = Uri.parse("content://provider/Justificante_doc_2026-04-10.pdf")
        assertTrue(shareLocalSigningReceiptPdf(launcher, uri, "Justificante_doc_2026-04-10.pdf"))
        val chooser = launcher.started.single()
        @Suppress("DEPRECATION")
        val inner = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals("application/pdf", inner.type)
    }

    @Test
    fun receiptBuilderFailsClosedWithoutSignedAtOrValidSha256() {
        val destination = LocalSigningDestination("content://provider/doc.csig", "doc.csig")
        val fixedNow = Instant.parse("2026-04-10T10:00:00Z")
        val missingSignedAt = LocalSigningReceiptSnapshot(
            documentName = "doc.pdf",
            sha256Hex = "ab".repeat(32),
            signerCommonName = "Ana López",
            signedAt = null,
        )
        val missingDigest = LocalSigningReceiptSnapshot(
            documentName = "doc.pdf",
            sha256Hex = "",
            signerCommonName = "Ana López",
            signedAt = fixedNow,
        )
        val invalidDigest = LocalSigningReceiptSnapshot(
            documentName = "doc.pdf",
            sha256Hex = "not-a-valid-sha256-digest",
            signerCommonName = "Ana López",
            signedAt = fixedNow,
        )
        assertNull(buildLocalSigningReceiptData(null, destination))
        assertNull(buildLocalSigningReceiptData(missingSignedAt, destination))
        assertNull(buildLocalSigningReceiptData(missingDigest, destination))
        assertNull(buildLocalSigningReceiptData(invalidDigest, destination))
    }

    @Test
    fun fnmtRenewalRadarShowsWithinSixtyDaysAndFlagsTaxCampaignOverlap() {
        val now = Instant.parse("2026-03-25T12:00:00Z")
        val summary45Days = CertificateSummary(
            ownerName = "Ana López",
            issuerName = "CN=AC FNMT Usuarios, O=FNMT-RCM",
            validFrom = now.minusSeconds(86_400L * 300),
            validUntil = Instant.parse("2026-05-09T12:00:00Z"),
        )
        val snapshot = CertificateClockSnapshot(now, ZoneOffset.UTC)
        val radar = evaluateCertificateRenewalRadar(summary45Days, snapshot)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, radar.assessment.status)
        assertEquals(RecognizedCertificateIssuer.FNMT_RCM, radar.recognizedIssuer)
        assertTrue(radar.assessment.overlapsTaxWindow)
        val copy = checkNotNull(formatRenewalRadarCopy(radar, Locale("es", "ES")))
        assertTrue(copy.contains("60 días"))
        assertTrue(copy.contains("AEAT"))

        rule.setContent { JuntaFirmaTheme { CertificateExpirationNotice(summary45Days, snapshot) } }
        rule.onNodeWithTag("certificate-expiration-notice").assertDoesNotExist()
        rule.onNodeWithTag("certificate-fnmt-renewal-radar")
            .assertIsDisplayed()
            .assertTextContains("AEAT", substring = true)
    }

    @Test
    fun connectivitySheetRendersFourCheckDoctorAndShareSolutionCopy() {
        val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://sede.agenciatributaria.gob.es"))
        rule.setContent {
            JuntaFirmaTheme {
                BrowserConnectivityDiagnosticsSheet(
                    target = target,
                    probe = { _, _ -> ConnectivityDiagnosticResult.Reachable(5, 5, 5) },
                    onClose = {},
                )
            }
        }
        rule.onNodeWithTag("connection-doctor-section").performScrollTo().assertIsDisplayed()
        HealthCheckId.entries.forEach { id ->
            rule.onNodeWithTag("health-check-${id.name.lowercase(Locale.ROOT)}")
                .performScrollTo()
                .assertIsDisplayed()
        }
        rule.onNodeWithTag("diagnostics-share-solution").performScrollTo().assertIsDisplayed()

        val launcher = RecordingContext()
        val message = ShareSolutionCopy.build(Locale("es", "ES"), portalName = target.host)
        assertTrue(shareSolutionCopy(launcher, message))
        val chooser = launcher.started.single()
        @Suppress("DEPRECATION")
        val inner = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals("text/plain", inner.type)
        assertTrue(inner.getStringExtra(Intent.EXTRA_TEXT).orEmpty().contains(target.host))
    }

    @Test
    fun localHealthDoctorRefreshesOnResumeAndObservedInputChange() {
        val owner = TestLifecycleOwner()
        var refreshKey by mutableIntStateOf(0)
        var evaluations = 0
        val sampleInput: (Context) -> AppHealthCheckInput = {
            evaluations += 1
            AppHealthCheckInput(
                certificate = CertificateHealthInput.Missing,
                afirmaHandler = AfirmaHandlerState.REGISTERED_DEFAULT,
                notifications = NotificationHealthState.ENABLED,
                systemClock = SystemClockHealthInput(
                    now = Instant.parse("2026-04-10T10:00:00Z"),
                    autoTimeEnabled = true,
                ),
            )
        }
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                JuntaFirmaTheme {
                    LocalHealthDoctorAndShareSection(
                        target = null,
                        locale = Locale("es", "ES"),
                        refreshKey = refreshKey,
                        collectInput = sampleInput,
                    )
                }
            }
        }
        val afterInitial = rule.runOnIdle { evaluations }
        assertTrue(afterInitial >= 1)
        rule.runOnUiThread { refreshKey = 1 }
        rule.runOnIdle { assertEquals(afterInitial + 1, evaluations) }
        rule.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        rule.runOnIdle { assertEquals(afterInitial + 2, evaluations) }
    }

    @Test
    fun reviewPromptPolicyHelpersRespectThresholdAndCooldown() {
        val now = Instant.parse("2026-06-01T12:00:00Z")
        val notEnough = ReviewPromptState(successfulSignatures = 1, recentSessionErrors = 0, lifetimePromptCount = 0)
        val blocked = evaluateLocalReviewPrompt(notEnough, now)
        assertFalse(blocked.shouldPrompt)
        assertEquals(ReviewSuppressionReason.INSUFFICIENT_SUCCESSFUL_SIGNATURES, blocked.suppressionReason)

        val eligible = notEnough.copy(successfulSignatures = 2)
        val allowed = evaluateLocalReviewPrompt(eligible, now)
        assertTrue(allowed.shouldPrompt)
        assertNull(allowed.suppressionReason)

        val recorded = recordLocalReviewPromptShown(eligible, now)
        assertEquals(1, recorded.lifetimePromptCount)
        val after = evaluateLocalReviewPrompt(recorded, now)
        assertEquals(ReviewSuppressionReason.COOLDOWN_ACTIVE, after.suppressionReason)
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    private class RecordingContext : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) {
            started += intent
        }
    }
}
