package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

/** Use the empty reader's space for the two available paths, with no extra step or fixed text height. */
@Composable
internal fun HomeImportGuide() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .firmaBodyRecess(JuntaFieldShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.certificate_copy),
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            color = JuntaInk,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.home_onboarding_export),
            modifier = Modifier.fillMaxWidth(),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.home_onboarding_browse),
            modifier = Modifier.fillMaxWidth(),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Recovery text supplements the existing announced reason; it never initiates an action. */
@StringRes
internal fun CertificateUiError.homeRecoveryStep(): Int = when (this) {
    CertificateUiError.INVALID_PASSWORD,
    CertificateUiError.PASSWORD_INVALID_OR_FILE -> R.string.home_recovery_password
    CertificateUiError.INVALID_PKCS12_FILE,
    CertificateUiError.FILE_TOO_LARGE,
    CertificateUiError.MULTIPLE_PRIVATE_KEYS,
    CertificateUiError.PRIVATE_KEY_MISSING,
    CertificateUiError.KEY_CERTIFICATE_MISMATCH,
    CertificateUiError.UNSUPPORTED_FILE -> R.string.home_recovery_export
    CertificateUiError.UNSUPPORTED_PKCS12_ENCRYPTION -> R.string.home_recovery_encryption
    CertificateUiError.CERTIFICATE_NOT_X509,
    CertificateUiError.UNSUPPORTED_KEY_TYPE,
    CertificateUiError.KEY_USAGE_NOT_PERMITTED,
    CertificateUiError.CERTIFICATE_NOT_USABLE -> R.string.home_recovery_signing
    CertificateUiError.CERTIFICATE_EXPIRED -> R.string.home_recovery_renew
    CertificateUiError.CERTIFICATE_NOT_YET_VALID -> R.string.home_recovery_wait
    CertificateUiError.DOCUMENT_UNAVAILABLE,
    CertificateUiError.PERMISSION_DENIED -> R.string.home_recovery_reselect_file
    CertificateUiError.CATALOG_FULL,
    CertificateUiError.ALREADY_SAVED -> R.string.home_recovery_saved
    CertificateUiError.STORAGE_FAILURE -> R.string.home_recovery_storage
    CertificateUiError.CERTIFICATE_NOT_SELECTED -> R.string.home_onboarding_browse
}
