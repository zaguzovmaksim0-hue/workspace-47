package dev.junta.firmamobile.ui.offlineverification

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import dev.junta.firmamobile.R
import dev.junta.firmamobile.cadesengine.CadesEngine
import dev.junta.firmamobile.eutlclassifier.EutlClassifier
import dev.junta.firmamobile.tsastamp.TsaCheck
import dev.junta.firmamobile.tsastamp.TsaImprint
import java.security.cert.X509Certificate
import java.time.Instant
import dev.junta.firmamobile.signatureverify.PadesReview
import dev.junta.firmamobile.signatureverify.RevisionStatus
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.xadesinspector.XadesInspector
import kotlinx.coroutines.CancellationException

/** Supplementary counts only. A partial inspection can neither upgrade nor replace a full verdict. */
internal data class OfflineEvidence(@StringRes val label: Int, val count: Int)

internal fun inspectEvidence(
    bytes: ByteArray,
    original: ByteArray?,
    xml: Boolean,
    pdf: Boolean,
): OfflineEvidence? = try {
    when {
        pdf -> {
            val signatures = PadesReview.inspect(bytes).signatures
            signatures.takeIf { list -> list.isNotEmpty() && list.all { it.status == RevisionStatus.VERIFIED } }
                ?.let { OfflineEvidence(R.string.dv_revisions, it.size) }
        }
        xml -> {
            val signed = XadesInspector.inspect(bytes, original).signatures.filter { it.signedDataIntact }
            signed.takeIf { it.isNotEmpty() }?.let { data ->
                OfflineEvidence(R.string.dv_xml, data.count { it.coversDocument })
            }
        }
        else -> {
            val cms = CadesEngine().verify(bytes, original)
            cms.takeIf { it.integrity.status == OfflineCmsStatus.VERIFIED }
                ?.let { OfflineEvidence(R.string.dv_cms, it.signingCertificateV2Count) }
        }
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
} catch (_: StackOverflowError) {
    null
} catch (_: OutOfMemoryError) {
    null
}

/** Additional checks have independent inputs; none can promote an existing signature verdict. */
internal val LocalEvidenceChoices = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

@StringRes
internal fun inspectCertificateClaim(certificate: X509Certificate, now: Instant): Int {
    val finding = EutlClassifier().classify(certificate, now)
    return when {
        !finding.inValidityWindow -> R.string.dv_dates_out
        finding.claims.issue == null && finding.claims.compliant -> R.string.dv_qc_claim
        else -> R.string.dv_no_qc
    }
}

internal fun checkArchivedTimestamp(original: ByteArray, token: ByteArray): Instant? {
    val check = TsaImprint.of(original).verifyArchivedToken(token)
    return (check as? TsaCheck.IntegrityOnly)?.generatedAtUtc
}

@Composable
internal fun AdditionalEvidenceInputs(state: OfflineVerificationState) {
    if (!state.hasSelection && state.picking == null && !state.busy) LocalEvidenceChoices.current?.invoke()
}
