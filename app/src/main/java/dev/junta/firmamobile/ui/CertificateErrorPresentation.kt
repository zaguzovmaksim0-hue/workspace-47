package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateErrorCode

/** Typed display mapping only; no failure details or certificate state enter this boundary. */
internal object CertificateErrorPresentation {
    private val uiErrors: Map<CertificateErrorCode, CertificateUiError> = mapOf(
        CertificateErrorCode.FILE_TOO_LARGE to CertificateUiError.FILE_TOO_LARGE,
        CertificateErrorCode.INVALID_PASSWORD_OR_FILE to CertificateUiError.PASSWORD_INVALID_OR_FILE,
        CertificateErrorCode.INVALID_PASSWORD to CertificateUiError.INVALID_PASSWORD,
        CertificateErrorCode.INVALID_PKCS12_FILE to CertificateUiError.INVALID_PKCS12_FILE,
        CertificateErrorCode.UNSUPPORTED_PKCS12_ENCRYPTION to CertificateUiError.UNSUPPORTED_PKCS12_ENCRYPTION,
        CertificateErrorCode.TOO_MANY_ENTRIES to CertificateUiError.CERTIFICATE_NOT_USABLE,
        CertificateErrorCode.PRIVATE_KEY_MISSING to CertificateUiError.PRIVATE_KEY_MISSING,
        CertificateErrorCode.MULTIPLE_PRIVATE_KEYS to CertificateUiError.MULTIPLE_PRIVATE_KEYS,
        CertificateErrorCode.CERTIFICATE_NOT_X509 to CertificateUiError.CERTIFICATE_NOT_X509,
        CertificateErrorCode.CHAIN_TOO_LONG to CertificateUiError.CERTIFICATE_NOT_USABLE,
        CertificateErrorCode.UNSUPPORTED_KEY_TYPE to CertificateUiError.UNSUPPORTED_KEY_TYPE,
        CertificateErrorCode.CERTIFICATE_EXPIRED to CertificateUiError.CERTIFICATE_EXPIRED,
        CertificateErrorCode.CERTIFICATE_NOT_YET_VALID to CertificateUiError.CERTIFICATE_NOT_YET_VALID,
        CertificateErrorCode.KEY_USAGE_NOT_PERMITTED to CertificateUiError.KEY_USAGE_NOT_PERMITTED,
        CertificateErrorCode.KEY_CERTIFICATE_MISMATCH to CertificateUiError.KEY_CERTIFICATE_MISMATCH,
        CertificateErrorCode.NO_CERTIFICATE_SELECTED to CertificateUiError.CERTIFICATE_NOT_SELECTED,
        CertificateErrorCode.DOCUMENT_UNAVAILABLE to CertificateUiError.DOCUMENT_UNAVAILABLE,
        CertificateErrorCode.REFERENCE_STORAGE_FAILURE to CertificateUiError.STORAGE_FAILURE,
    )

    init {
        check(uiErrors.keys == CertificateErrorCode.entries.toSet())
    }

    fun forCode(code: CertificateErrorCode): CertificateUiError = uiErrors.getValue(code)
}

/** Keep the next step separate from the diagnosis, especially when the cause is not known. */
enum class CertificateUiError(
    @get:StringRes internal val helpTitleRes: Int,
    @get:StringRes internal val recoveryHintRes: Int,
) {
    PASSWORD_INVALID_OR_FILE(R.string.wave13_dialogs_diagnosis_ambiguous, R.string.wave13_dialogs_password_file),
    INVALID_PASSWORD(R.string.error_invalid_password, R.string.wave13_dialogs_password),
    INVALID_PKCS12_FILE(R.string.wave13_dialogs_diagnosis_file, R.string.wave13_dialogs_file),
    UNSUPPORTED_PKCS12_ENCRYPTION(R.string.wave13_dialogs_diagnosis_protection, R.string.wave13_dialogs_encryption),
    FILE_TOO_LARGE(R.string.error_file_too_large, R.string.wave13_dialogs_single),
    PRIVATE_KEY_MISSING(R.string.error_private_key_missing, R.string.wave13_dialogs_private_key),
    MULTIPLE_PRIVATE_KEYS(R.string.error_multiple_private_keys, R.string.wave13_dialogs_single),
    CERTIFICATE_NOT_X509(R.string.wave13_dialogs_diagnosis_type, R.string.wave13_dialogs_file),
    UNSUPPORTED_KEY_TYPE(R.string.wave13_dialogs_diagnosis_key, R.string.wave13_dialogs_other),
    CERTIFICATE_EXPIRED(R.string.error_certificate_expired, R.string.wave13_dialogs_expired),
    CERTIFICATE_NOT_YET_VALID(R.string.error_certificate_not_yet_valid, R.string.wave13_dialogs_early),
    KEY_USAGE_NOT_PERMITTED(R.string.error_key_usage, R.string.wave13_dialogs_signing),
    KEY_CERTIFICATE_MISMATCH(R.string.error_key_mismatch, R.string.wave13_dialogs_match),
    UNSUPPORTED_FILE(R.string.error_unsupported_file, R.string.wave13_dialogs_file),
    DOCUMENT_UNAVAILABLE(R.string.error_document_unavailable, R.string.wave13_dialogs_access),
    PERMISSION_DENIED(R.string.error_permission_denied, R.string.wave13_dialogs_access),
    CATALOG_FULL(R.string.error_catalog_full, R.string.wave13_dialogs_full),
    ALREADY_SAVED(R.string.error_already_saved, R.string.wave13_dialogs_saved),
    STORAGE_FAILURE(R.string.error_storage, R.string.wave13_dialogs_storage),
    CERTIFICATE_NOT_SELECTED(R.string.error_not_selected, R.string.wave13_dialogs_select),
    CERTIFICATE_NOT_USABLE(R.string.error_not_usable, R.string.wave13_dialogs_other),
}

private val certificateHelpOrder = listOf(
    CertificateUiError.INVALID_PASSWORD, CertificateUiError.INVALID_PKCS12_FILE, CertificateUiError.CERTIFICATE_EXPIRED,
).let { common -> common + CertificateUiError.entries.filterNot { it in common } }

@Composable
internal fun ColumnScope.certificateHelpList() {
    LazyColumn(Modifier.weight(1f).testTag("certificate-help-list"), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(certificateHelpOrder, key = { it.name }) { error ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(error.helpTitleRes), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                Text(stringResource(error.recoveryHintRes), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
