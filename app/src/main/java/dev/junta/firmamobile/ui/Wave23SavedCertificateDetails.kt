package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.DateTimeException
import java.util.Locale

internal fun retainSavedDetails(expanded: Set<String>, ids: Set<String>): Set<String> =
    expanded.intersect(ids)

internal fun toggleSavedDetails(expanded: Set<String>, ids: Set<String>, id: String): Set<String> {
    val retained = retainSavedDetails(expanded, ids)
    return when {
        id !in ids -> retained
        id in retained -> retained - id
        else -> retained + id
    }
}

internal data class Wave23SavedSummary(
    val expiry: String?,
    val status: CertificateValidityStatus?,
    val missingDetailsRes: Int?,
) {
    val warning: Boolean get() = status != null && status != CertificateValidityStatus.VALID
}

/** An absent/unrepresentable date cannot be presented as a known valid interval. */
internal fun wave23SavedSummary(
    row: SavedCertificateRowPresentation,
    clock: CertificateClockSnapshot,
    locale: Locale,
): Wave23SavedSummary {
    val expiry = row.expiryText(locale, clock.zone)
    val summary = row.summary
    val knownInterval = summary != null && expiry != null && summary.validFrom <= summary.validUntil &&
        try {
            summary.validFrom.atZone(clock.zone)
            true
        } catch (_: DateTimeException) {
            false
        }
    val status = row.validity(clock)
    val visibleStatus = status.takeIf {
        knownInterval || it == CertificateValidityStatus.EXPIRED || it == CertificateValidityStatus.NOT_YET_VALID
    }
    return Wave23SavedSummary(expiry, visibleStatus, row.missingDetailsRes)
}

@Composable
internal fun wave23SavedSummary(row: SavedCertificateRowPresentation, clock: CertificateClockSnapshot) {
    val presentation = rememberHomeLocalePresentation()
    val summary = wave23SavedSummary(row, clock, presentation.locale)
    val hint = summary.missingDetailsRes
    if (hint != null) {
        wave23DetailText(presentation.text(hint))
    } else {
        val expiry = summary.expiry
        wave23DetailText(
            if (expiry != null) presentation.text(R.string.certificate_valid_until, expiry)
            else presentation.text(R.string.wave11_saved_cert_unknown_date),
        )
        summary.status?.let { wave23DetailText(presentation.text(it.labelRes()), summary.warning) }
    }
}

@Composable
internal fun wave23SavedDetails(
    row: SavedCertificateRowPresentation,
    name: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    if (row.summary == null && row.entry.signingKey == null) return
    wave23SavedDetailsToggle(row, name, expanded, onToggle)
    if (expanded) wave23SavedDetailsContent(row)
}

@Composable
internal fun wave23SavedDetailsToggle(
    row: SavedCertificateRowPresentation,
    name: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    compact: Boolean = false,
) {
    val id = row.entry.id
    val label = stringResource(when {
        expanded -> R.string.wave23_saved_details_hide
        compact -> R.string.home_saved_details
        else -> R.string.wave23_saved_details_show
    })
    val description = stringResource(R.string.wave23_saved_details_named, name)
    val state = stringResource(
        if (expanded) R.string.wave23_saved_details_expanded else R.string.wave23_saved_details_collapsed,
    )
    TextButton(
        onClick = onToggle,
        modifier = Modifier.then(if (compact) Modifier else Modifier.fillMaxWidth())
            .heightIn(min = 48.dp).testTag("saved-details-toggle-$id").semantics {
            contentDescription = description
            stateDescription = state
        },
    ) { if (compact) Text(label) else ConsentActionLabel(label) }
}

@Composable
internal fun wave23SavedDetailsContent(row: SavedCertificateRowPresentation) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("saved-details-content-${row.entry.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        row.summary?.let { summary ->
            val issuer = summary.issuerName.takeIf(String::isNotBlank)
            wave23DetailText(
                if (issuer == null) stringResource(R.string.wave11_saved_cert_unknown_issuer)
                else stringResource(R.string.certificate_issuer, certificateDisplayNameText(issuer)),
            )
        }
        row.entry.reference?.let { reference ->
            wave23DetailText(certificateDisplayNameText(reference.displayName))
        }
        row.entry.signingKey?.let { key ->
            val level = if (key.level == StoredKeystoreLevel.STRONGBOX) R.string.keystore_key_strongbox
                else R.string.keystore_key_tee
            wave23DetailText(stringResource(level))
        }
    }
}

@Composable
private fun wave23DetailText(text: String, warning: Boolean = false) {
    Text(
        text = AnnotatedString(text),
        modifier = Modifier.fillMaxWidth(),
        color = if (warning) MaterialTheme.colorScheme.error else JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall,
    )
}
