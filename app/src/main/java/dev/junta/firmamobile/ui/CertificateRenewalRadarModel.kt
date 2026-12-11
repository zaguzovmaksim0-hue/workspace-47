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

/**
 * Local UI advisory model for certificate renewal radar.
 *
 * [recognizedIssuer] and [isApplicableFnmtCitizenProfile] are derived purely from heuristic
 * X.500 name matching and do NOT verify cryptographic PKIX trust or revocation status.
 */
internal data class CertificateRenewalRadarModel(
    val assessment: FnmtRenewalAssessment,
    val recognizedIssuer: RecognizedCertificateIssuer,
    val isApplicableFnmtCitizenProfile: Boolean,
)

internal fun evaluateCertificateRenewalRadar(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
): CertificateRenewalRadarModel {
    val recognizedIssuer = CertificateHealthInspector.recognizeIssuer(summary.issuerName)
    val isApplicableCitizenProfile = CertificateHealthInspector.isApplicableFnmtCitizenProfile(
        recognizedIssuer = recognizedIssuer,
        issuerDistinguishedName = summary.issuerName,
        subjectDistinguishedName = summary.ownerName,
    )
    return CertificateRenewalRadarModel(
        assessment = FnmtRenewalWindowPolicy.evaluate(
            notAfter = summary.validUntil,
            now = snapshot.now,
            zoneId = FnmtRenewalWindowPolicy.SPAIN_ZONE_ID,
        ),
        recognizedIssuer = recognizedIssuer,
        isApplicableFnmtCitizenProfile = isApplicableCitizenProfile,
    )
}

internal fun formatRenewalRadarCopy(
    radar: CertificateRenewalRadarModel,
    locale: Locale,
): String? {
    val assessment = radar.assessment
    val lang = DiagnosticLocale.fromLocale(locale)
    return if (radar.isApplicableFnmtCitizenProfile) {
        formatFnmtCitizenRadarCopy(assessment, lang)
            ?.plus(formatRenewalRadarTaxSuffix(assessment, lang))
    } else {
        formatNeutralIssuerCheckCopy(assessment, lang)
    }
}

private fun formatFnmtCitizenRadarCopy(
    assessment: FnmtRenewalAssessment,
    lang: DiagnosticLocale,
): String? = when (assessment.status) {
    FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> when (lang) {
        DiagnosticLocale.ES ->
            "Aviso orientativo FNMT Persona Física (${assessment.daysRemaining} d): ventana de 60 días " +
                "sujeta a elegibilidad FNMT (emisor detectado por heurística de nombre, no confianza criptográfica)."
        DiagnosticLocale.EN ->
            "FNMT Persona Física advisory (${assessment.daysRemaining}d): 60-day renewal window subject to " +
                "FNMT eligibility (issuer matched by name heuristic, not cryptographic trust)."
        DiagnosticLocale.RU ->
            "Справка FNMT (физлицо, ${assessment.daysRemaining} дн.): окно 60 дн. зависит от правил FNMT " +
                "(издатель определён эвристикой по имени, не криптографическая проверка доверия)."
    }
    FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED -> when (lang) {
        DiagnosticLocale.ES ->
            "Renovación online FNMT Persona Física cerrada; requiere nueva emisión (vídeo, DNIe u oficina). " +
                "Emisor detectado por heurística de nombre, no confianza criptográfica."
        DiagnosticLocale.EN ->
            "FNMT Persona Física online renewal closed; new issuance required (video ID, DNIe, or office). " +
                "Issuer matched by name heuristic, not cryptographic trust."
        DiagnosticLocale.RU ->
            "Онлайн-продление FNMT (физлицо) закрыто; требуется новый выпуск (видео, DNIe или офис). " +
                "Издатель определён эвристикой по имени, не криптографическая проверка доверия."
    }
    FnmtRenewalWindowStatus.HEALTHY -> null
}

private fun formatNeutralIssuerCheckCopy(
    assessment: FnmtRenewalAssessment,
    lang: DiagnosticLocale,
): String? = when (assessment.status) {
    FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN -> when (lang) {
        DiagnosticLocale.ES ->
            "Aviso de renovación (${assessment.daysRemaining} d): comprueba los requisitos y plazos con tu " +
                "autoridad emisora (reconocimiento heurístico por nombre, no confianza criptográfica)."
        DiagnosticLocale.EN ->
            "Renewal advisory (${assessment.daysRemaining}d): check renewal rules and deadlines with your " +
                "issuing authority (heuristic name match, not cryptographic trust)."
        DiagnosticLocale.RU ->
            "Справка по продлению (${assessment.daysRemaining} дн.): уточните правила и сроки у вашего " +
                "издателя (эвристика по имени, не криптографическое доверие)."
    }
    FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED -> when (lang) {
        DiagnosticLocale.ES ->
            "Certificado caducado: consulta el procedimiento de reemisión con tu autoridad emisora " +
                "(reconocimiento heurístico por nombre, no confianza criptográfica)."
        DiagnosticLocale.EN ->
            "Certificate expired: check re-issuance procedures with your issuing authority " +
                "(heuristic name match, not cryptographic trust)."
        DiagnosticLocale.RU ->
            "Сертификат истёк: уточните порядок перевыпуска у вашего издателя " +
                "(эвристика по имени, не криптографическое доверие)."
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

private fun formatRadarCardHeading(
    isApplicableFnmtCitizenProfile: Boolean,
    lang: DiagnosticLocale,
): String = if (isApplicableFnmtCitizenProfile) {
    when (lang) {
        DiagnosticLocale.ES -> "Radar de renovación FNMT"
        DiagnosticLocale.EN -> "FNMT renewal radar"
        DiagnosticLocale.RU -> "Радар продления FNMT"
    }
} else {
    when (lang) {
        DiagnosticLocale.ES -> "Aviso de renovación del certificado"
        DiagnosticLocale.EN -> "Certificate renewal advisory"
        DiagnosticLocale.RU -> "Справка по продлению сертификата"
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
    val headingText = formatRadarCardHeading(
        isApplicableFnmtCitizenProfile = radar.isApplicableFnmtCitizenProfile,
        lang = DiagnosticLocale.fromLocale(locale),
    )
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
