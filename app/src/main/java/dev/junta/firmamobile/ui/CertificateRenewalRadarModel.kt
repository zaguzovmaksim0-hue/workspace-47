package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.radar.CertificateHealthInspector
import dev.junta.firmamobile.certificate.radar.FnmtRenewalAssessment
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowPolicy
import dev.junta.firmamobile.certificate.radar.FnmtRenewalWindowStatus
import dev.junta.firmamobile.certificate.radar.RecognizedCertificateIssuer
import dev.junta.firmamobile.diagnostics.DiagnosticLocale
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.util.Locale

internal data class CertificateRenewalRadarModel(
    val assessment: FnmtRenewalAssessment,
    val recognizedIssuer: RecognizedCertificateIssuer,
)

internal fun evaluateCertificateRenewalRadar(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
): CertificateRenewalRadarModel = CertificateRenewalRadarModel(
    assessment = FnmtRenewalWindowPolicy.evaluate(
        notAfter = summary.validUntil,
        now = snapshot.now,
        zoneId = FnmtRenewalWindowPolicy.SPAIN_ZONE_ID,
    ),
    recognizedIssuer = CertificateHealthInspector.recognizeIssuer(summary.issuerName),
)

internal fun formatRenewalRadarCopy(
    radar: CertificateRenewalRadarModel,
    locale: Locale,
): String? = if (radar.recognizedIssuer != RecognizedCertificateIssuer.FNMT_RCM) {
    null
} else {
    val assessment = radar.assessment
    val lang = DiagnosticLocale.fromLocale(locale)
    formatRenewalRadarBaseCopy(assessment, lang)?.plus(formatRenewalRadarTaxSuffix(assessment, lang))
}

private fun formatRenewalRadarBaseCopy(
    assessment: FnmtRenewalAssessment,
    lang: DiagnosticLocale,
): String? = when (assessment.status) {
    FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> when (lang) {
        DiagnosticLocale.ES ->
            "Aviso FNMT: ventana orientativa de 60 días (${assessment.daysRemaining} d); sujeto a elegibilidad FNMT."
        DiagnosticLocale.EN ->
            "FNMT advisory: 60-day renewal window (${assessment.daysRemaining}d); subject to FNMT eligibility."
        DiagnosticLocale.RU ->
            "Справка FNMT: ориентировочное окно 60 дн. (${assessment.daysRemaining} дн.); зависит от правил FNMT."
    }
    FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED -> when (lang) {
        DiagnosticLocale.ES ->
            "Renovación online FNMT cerrada; requiere nueva emisión (vídeo, DNIe u oficina)."
        DiagnosticLocale.EN ->
            "FNMT online renewal closed; new issuance required (video ID, DNIe, or office)."
        DiagnosticLocale.RU ->
            "Онлайн-продление FNMT закрыто; требуется новый выпуск (видео, DNIe или офис)."
    }
    FnmtRenewalWindowStatus.HEALTHY -> null
}

private fun formatRenewalRadarTaxSuffix(
    assessment: FnmtRenewalAssessment,
    lang: DiagnosticLocale,
): String {
    if (!assessment.overlapsTaxWindow) return ""
    val windows = assessment.overlappingTaxWindows.joinToString("/") { it.name }
    return when (lang) {
        DiagnosticLocale.ES -> " Indicador aproximado de campaña fiscal AEAT ($windows, no plazo oficial)."
        DiagnosticLocale.EN -> " Approximate AEAT tax campaign indicator ($windows, not an official deadline)."
        DiagnosticLocale.RU -> " Ориентировочный период кампании AEAT ($windows, не официальный срок)."
    }
}

@Composable
internal fun CertificateRenewalRadarInlineNote(
    radar: CertificateRenewalRadarModel,
    locale: Locale,
) {
    val copy = remember(radar, locale) { formatRenewalRadarCopy(radar, locale) } ?: return
    Text(
        text = copy,
        modifier = Modifier.fillMaxWidth().testTag("certificate-fnmt-renewal-radar-note"),
        color = JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
internal fun CertificateFnmtRadarCard(
    radar: CertificateRenewalRadarModel,
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    val copy = remember(radar, locale) { formatRenewalRadarCopy(radar, locale) } ?: return
    val headingText = when (DiagnosticLocale.fromLocale(locale)) {
        DiagnosticLocale.ES -> "Radar de renovación FNMT"
        DiagnosticLocale.EN -> "FNMT renewal radar"
        DiagnosticLocale.RU -> "Радар продления FNMT"
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("certificate-fnmt-renewal-radar")
            .firmaBodyRecess(JuntaFieldShape, depth = 3.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        FirmaLed(state = FirmaLedState.WARN, modifier = Modifier.padding(top = 6.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = headingText,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                color = JuntaInk,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = copy,
                modifier = Modifier.fillMaxWidth(),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
