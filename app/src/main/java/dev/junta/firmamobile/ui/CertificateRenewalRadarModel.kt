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
        zoneId = snapshot.zone,
    ),
    recognizedIssuer = CertificateHealthInspector.recognizeIssuer(summary.issuerName),
)

internal fun formatRenewalRadarCopy(
    radar: CertificateRenewalRadarModel,
    locale: Locale,
): String? {
    val assessment = radar.assessment
    val lang = DiagnosticLocale.fromLocale(locale)
    val base = formatRenewalRadarBaseCopy(assessment, lang) ?: return null
    return base + formatRenewalRadarTaxSuffix(assessment, lang)
}

private fun formatRenewalRadarBaseCopy(
    assessment: FnmtRenewalAssessment,
    lang: DiagnosticLocale,
): String? = when (assessment.status) {
    FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> when (lang) {
        DiagnosticLocale.ES -> "Ventana FNMT de 60 días abierta (${assessment.daysRemaining} d)."
        DiagnosticLocale.EN -> "FNMT 60-day online renewal window open (${assessment.daysRemaining}d)."
        DiagnosticLocale.RU -> "Открыто окно онлайн-продления FNMT 60 дн. (${assessment.daysRemaining} дн.)."
    }
    FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED -> when (lang) {
        DiagnosticLocale.ES -> "Renovación online cerrada; requiere acreditación presencial."
        DiagnosticLocale.EN -> "Online renewal closed; in-person accreditation required."
        DiagnosticLocale.RU -> "Онлайн-продление закрыто; требуется очное подтверждение."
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
        DiagnosticLocale.ES -> " Coincide con campaña fiscal AEAT ($windows)."
        DiagnosticLocale.EN -> " Overlaps AEAT tax campaign ($windows)."
        DiagnosticLocale.RU -> " Совпадает с налоговым периодом AEAT ($windows)."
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
