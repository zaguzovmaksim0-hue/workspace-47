package dev.junta.firmamobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.diagnostics.AfirmaHandlerState
import dev.junta.firmamobile.diagnostics.AppHealthCheckEngine
import dev.junta.firmamobile.diagnostics.AppHealthCheckInput
import dev.junta.firmamobile.diagnostics.CertificateHealthInput
import dev.junta.firmamobile.diagnostics.DiagnosticLocale
import dev.junta.firmamobile.diagnostics.HealthStatus
import dev.junta.firmamobile.diagnostics.NotificationHealthState
import dev.junta.firmamobile.diagnostics.ReviewPromptDecision
import dev.junta.firmamobile.diagnostics.ReviewPromptPolicy
import dev.junta.firmamobile.diagnostics.ReviewPromptState
import dev.junta.firmamobile.diagnostics.ShareSolutionCopy
import dev.junta.firmamobile.diagnostics.SystemClockHealthInput
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.ui.polish.CryptoStampHaptics
import dev.junta.firmamobile.ui.polish.CryptoStampMetadata
import dev.junta.firmamobile.ui.polish.CryptoStampSuccessOverlay
import dev.junta.firmamobile.ui.stamp.PdfPageGeometry
import dev.junta.firmamobile.ui.stamp.PdfPagePreviewSnapshot
import dev.junta.firmamobile.ui.stamp.PdfPageSize
import dev.junta.firmamobile.ui.stamp.PdfStampPlacementSheet
import dev.junta.firmamobile.ui.stamp.PdfStampPlacementState
import dev.junta.firmamobile.ui.stamp.PdfStampPreviewInfo
import dev.junta.firmamobile.ui.stamp.PdfStampRect
import dev.junta.firmamobile.ui.stamp.PdfStampSheetCallbacks
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation

private const val A4_WIDTH_PT = 595f
private const val MIN_PAGE_HEIGHT_PT = 200f
private const val MAX_PAGE_HEIGHT_PT = 1600f
private val STAMP_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

@Composable
internal fun LocalPdfStampPlacementAction(
    state: LocalFileSigningState.Review,
    onConfirmed: (PdfStampPlacementState, PdfStampRect) -> Unit,
) {
    val previewSource = state.previewSource ?: return
    val lang = DiagnosticLocale.fromLocale(rememberHomeLocalePresentation().locale)
    var sheetOpen by remember(state.token) { mutableStateOf(false) }
    var confirmedRect by remember(state.token) { mutableStateOf<PdfStampRect?>(null) }
    var placement by remember(state.token) {
        val dateText = STAMP_DATE_FORMATTER.withZone(ZoneOffset.UTC).format(Instant.now())
        val info = PdfStampPreviewInfo(state.certificateOwner, state.name, dateText)
        mutableStateOf(PdfStampPlacementState.initial(info))
    }
    val label = when (lang) {
        DiagnosticLocale.ES -> "Posicionar sello"
        DiagnosticLocale.EN -> "Position stamp"
        DiagnosticLocale.RU -> "Расположить штамп"
    }
    TextButton(
        onClick = { sheetOpen = true },
        modifier = consentActionModifier(Modifier.testTag("local-signing-stamp-button")),
    ) { ConsentActionLabel(label) }
    confirmedRect?.let { r ->
        val coords = "${r.llx.roundToInt()},${r.lly.roundToInt()}-${r.urx.roundToInt()},${r.ury.roundToInt()}"
        Text(
            "Pág. ${placement.oneBasedPageNumber}: $coords pt",
            Modifier.fillMaxWidth().testTag("local-signing-stamp-summary"),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (!sheetOpen) return
    LocalPdfStampSheetHost(
        token = state.token.toString(),
        previewSource = previewSource,
        placement = placement,
        callbacks = PdfStampSheetCallbacks(
            onStateChange = { placement = it },
            onConfirm = { next, rect ->
                placement = next; confirmedRect = rect; onConfirmed(next, rect); sheetOpen = false
            },
            onCancel = { sheetOpen = false },
        ),
    )
}

@Composable
private fun LocalPdfStampSheetHost(
    token: String,
    previewSource: PdfPreviewSource,
    placement: PdfStampPlacementState,
    callbacks: PdfStampSheetCallbacks,
) {
    val context = LocalContext.current
    var pageBitmap by remember(token) { mutableStateOf<Bitmap?>(null) }
    var pageLoading by remember(token) { mutableStateOf(true) }
    val session = remember(previewSource) { pdfPreviewSession(context.applicationContext, previewSource) }
    LaunchedEffect(session) { try { awaitCancellation() } finally { session.close() } }
    LaunchedEffect(session, placement.pageIndex) {
        pageLoading = true
        runCatching { session.read(placement.pageIndex) }.getOrNull()?.let { page ->
            pageBitmap = page.image
            val h = (A4_WIDTH_PT * page.image.height / page.image.width.coerceAtLeast(1))
                .coerceIn(MIN_PAGE_HEIGHT_PT, MAX_PAGE_HEIGHT_PT)
            val size = PdfPageSize(A4_WIDTH_PT, h)
            if (page.pageCount != placement.pageCount || size != placement.pageSizePt) {
                callbacks.onStateChange(
                    placement.copy(pageCount = page.pageCount.coerceAtLeast(1))
                        .withPage(placement.pageIndex, PdfPageGeometry(size)),
                )
            }
        }
        pageLoading = false
    }
    PdfStampPlacementSheet(
        state = placement,
        previewSnapshot = PdfPagePreviewSnapshot(
            documentDigest = token,
            pageIndex = placement.pageIndex,
            pageSizePt = placement.pageSizePt,
            bitmap = pageBitmap,
            isLoading = pageLoading,
        ),
        callbacks = callbacks,
    )
}

@Composable
internal fun LocalSigningSuccessSection(
    state: LocalFileSigningState.Saved,
    snapshot: LocalSigningReceiptSnapshot?,
    onGenerateReceiptPdf: () -> Unit,
) {
    val context = LocalContext.current
    val locale = rememberHomeLocalePresentation().locale
    val receipt = remember(state.destination, snapshot) {
        buildLocalSigningReceiptData(snapshot, state.destination)
    }
    val metadata = remember(receipt) {
        CryptoStampMetadata(
            documentName = receipt.signedFileName.ifBlank { receipt.documentName },
            timestampLabel = receipt.signedAtUtcIso,
            sha256Hex = receipt.sha256Hex,
        )
    }
    val receiptLabel = when (DiagnosticLocale.fromLocale(locale)) {
        DiagnosticLocale.ES -> "Generar justificante PDF"
        DiagnosticLocale.EN -> "Generate PDF receipt"
        DiagnosticLocale.RU -> "Создать PDF-квитанцию"
    }
    LaunchedEffect(state) { CryptoStampHaptics.performStamp(context = context) }
    CryptoStampSuccessOverlay(metadata = metadata, playHaptics = false)
    TextButton(
        onClick = onGenerateReceiptPdf,
        modifier = consentActionModifier(Modifier.testTag("local-signing-receipt-pdf")),
    ) {
        ConsentActionLabel(receiptLabel)
    }
}

internal fun collectLocalHealthCheckInput(
    context: Context,
    now: Instant = Instant.now(),
): AppHealthCheckInput {
    val certInput = when (
        val state = (context.applicationContext as? JuntaFirmaApplication)
            ?.let { runCatching { it.certificateSession.state() }.getOrNull() }
    ) {
        is CertificateSessionState.Unlocked -> CertificateHealthInput.Installed(
            validFrom = state.summary.validFrom,
            validUntil = state.summary.validUntil,
            isUnlocked = true,
        )
        is CertificateSessionState.Locked -> CertificateHealthInput.Installed(
            validFrom = state.summary.validFrom,
            validUntil = state.summary.validUntil,
            isUnlocked = false,
        )
        else -> CertificateHealthInput.Missing
    }
    val afirmaState = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("afirma://"))
        val matches = context.packageManager.queryIntentActivities(intent, 0)
        when {
            matches.isEmpty() -> AfirmaHandlerState.UNAVAILABLE
            matches.first().activityInfo?.packageName == context.packageName -> AfirmaHandlerState.REGISTERED_DEFAULT
            else -> AfirmaHandlerState.REGISTERED_NON_DEFAULT
        }
    }.getOrDefault(AfirmaHandlerState.UNAVAILABLE)
    val notifications = runCatching {
        if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            NotificationHealthState.ENABLED
        } else {
            NotificationHealthState.DISABLED
        }
    }.getOrDefault(NotificationHealthState.DISABLED)
    val autoTime = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 0) == 1
    }.getOrDefault(true)
    return AppHealthCheckInput(
        certificate = certInput,
        afirmaHandler = afirmaState,
        notifications = notifications,
        systemClock = SystemClockHealthInput(now = now, autoTimeEnabled = autoTime),
    )
}

@Composable
internal fun LocalHealthDoctorAndShareSection(
    target: ConnectivityDiagnosticTarget?,
    locale: Locale,
) {
    val context = LocalContext.current
    val report = remember(context, locale) {
        AppHealthCheckEngine.evaluate(collectLocalHealthCheckInput(context), locale)
    }
    val shareMessage = remember(locale, target?.host) {
        ShareSolutionCopy.build(locale = locale, portalName = target?.host)
    }
    val doctorTitle = when (report.locale) {
        DiagnosticLocale.ES -> "Diagnóstico local (4 comprobaciones)"
        DiagnosticLocale.EN -> "Local health doctor (4 checks)"
        DiagnosticLocale.RU -> "Локальная диагностика (4 проверки)"
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("connection-doctor-section"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = doctorTitle,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleSmall,
        )
        report.checks.forEach { card ->
            val led = when (card.status) {
                HealthStatus.GREEN -> FirmaLedState.ON
                HealthStatus.AMBER -> FirmaLedState.WARN
                HealthStatus.RED -> FirmaLedState.ALERT
            }
            Row(
                modifier = Modifier.fillMaxWidth().testTag("health-check-${card.id.name.lowercase(Locale.ROOT)}"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FirmaLed(state = led, modifier = Modifier.padding(top = 4.dp))
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Text(card.title, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge)
                    Text(card.summary, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        TextButton(
            onClick = { shareSolutionCopy(context, shareMessage) },
            modifier = consentActionModifier(Modifier.testTag("diagnostics-share-solution")),
        ) {
            ConsentActionLabel(shareMessage.actionLabel)
        }
    }
}

internal fun evaluateLocalReviewPrompt(
    state: ReviewPromptState,
    now: Instant = Instant.now(),
): ReviewPromptDecision = ReviewPromptPolicy.evaluate(state, now)

internal fun recordLocalReviewPromptShown(
    state: ReviewPromptState,
    shownAt: Instant = Instant.now(),
): ReviewPromptState = ReviewPromptPolicy.recordPromptShown(state, shownAt)
