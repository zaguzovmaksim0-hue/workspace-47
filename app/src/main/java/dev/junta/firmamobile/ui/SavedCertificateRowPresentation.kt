package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import java.time.DateTimeException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Read-only projection: no file access, key lookup, or unlock while painting a saved entry. */
internal data class SavedCertificateRowPresentation(
    val entry: StoredCertificateEntry,
    val selected: Boolean,
    val summary: CertificateSummary?,
) {
    val displayName: String get() = summary?.ownerName?.takeIf(String::isNotBlank)
        ?: entry.signingKey?.displayName ?: entry.reference?.displayName.orEmpty()

    // Removing the active file must go through the main certificate's Forget action, not removeInactive.
    val removableHere: Boolean get() = !selected || entry.signingKey != null

    val missingDetailsRes: Int? get() = when {
        summary != null -> null
        entry.reference != null -> R.string.wave11_saved_cert_unlock_details
        else -> R.string.wave11_saved_cert_unavailable_details
    }

    fun validity(clock: CertificateClockSnapshot): CertificateValidityStatus? =
        summary?.let { clock.validity(it).status }

    fun expiryText(locale: Locale, zone: ZoneId): String? = summary?.let {
        try {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale).withZone(zone).format(it.validUntil)
        } catch (_: DateTimeException) {
            null
        }
    }
}

/** Select by exact file URI/key record, never by a possibly shared display name or issuer. */
internal fun savedCertificateRows(
    state: CertificateUiState,
    catalog: SavedCertificatesUiState,
): List<SavedCertificateRowPresentation> {
    val (file, details) = when (state) {
        is CertificateUiState.Unlocked -> state.reference to state.summary
        is CertificateUiState.Unlocking -> state.reference to state.summary
        is CertificateUiState.Locked -> state.reference to state.summary
        else -> null to null
    }
    val active = when {
        file != null -> catalog.entries.singleOrNull { it.signingKey == null && it.reference?.uri == file.uri }
        state is CertificateUiState.NoCertificate -> catalog.activeKey
        else -> null
    }
    return catalog.entries.map { entry ->
        val selected = entry == active
        val summary = if (selected) details ?: file?.summary ?: entry.reference?.summary else entry.reference?.summary
        SavedCertificateRowPresentation(entry, selected, summary)
    }.sortedByDescending { it.selected }
}
