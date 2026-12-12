package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateErrorCode
import java.text.Normalizer
import java.util.Locale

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

internal val certificateHelpOrder = listOf(
    CertificateUiError.INVALID_PASSWORD, CertificateUiError.INVALID_PKCS12_FILE, CertificateUiError.CERTIFICATE_EXPIRED,
).let { common -> common + CertificateUiError.entries.filterNot { it in common } }

// Search aliases are available in all five bundled languages, independently of the current UI locale.
private const val FNMT_HELP = "FNMT Fábrica Nacional de Moneda y Timbre"
private const val PKCS12_HELP = "PKCS12 PKCS#12 p12 pfx"
// A mobile keyboard, an issuer notice and the app UI can use different languages.
// Keywords only retrieve existing guidance; they never classify a certificate failure.
private const val PASSWORD_HELP = "contraseña password contrasenya pasahitza contrasinal"
private const val PRIVATE_KEY_HELP = "clave privada private key clau privada gako pribatua chave privada"
private const val EXPIRY_HELP = "caducado expired caducat iraungi caducou"
private const val MAX_CERTIFICATE_HELP_QUERY_LENGTH = 256
private const val SAVED_CERTIFICATE_HELP_QUERY_LIMIT = 512
private val certificateHelpKeywords = mapOf(
    CertificateUiError.PASSWORD_INVALID_OR_FILE to "$FNMT_HELP $PKCS12_HELP $PASSWORD_HELP",
    CertificateUiError.INVALID_PASSWORD to "$FNMT_HELP $PKCS12_HELP $PASSWORD_HELP",
    CertificateUiError.INVALID_PKCS12_FILE to "$FNMT_HELP $PKCS12_HELP",
    CertificateUiError.UNSUPPORTED_PKCS12_ENCRYPTION to "$FNMT_HELP $PKCS12_HELP",
    CertificateUiError.PRIVATE_KEY_MISSING to "$FNMT_HELP $PKCS12_HELP $PRIVATE_KEY_HELP",
    CertificateUiError.KEY_CERTIFICATE_MISMATCH to "$FNMT_HELP $PKCS12_HELP",
    CertificateUiError.CERTIFICATE_EXPIRED to
        "$FNMT_HELP $EXPIRY_HELP renovar renewal renew renovació berritu berritzea",
    CertificateUiError.CERTIFICATE_NOT_SELECTED to
        "$FNMT_HELP $PKCS12_HELP Android descargar download descarregar deskargatu",
    CertificateUiError.DOCUMENT_UNAVAILABLE to
        "Android descargar download descarregar deskargatu",
)

internal data class CertificateHelpEntry(
    val error: CertificateUiError,
    val title: String,
    val guidance: String,
    val keywords: String = certificateHelpKeywords[error].orEmpty(),
)

private val certificateHelpMarks = Regex("\\p{M}+")
private val certificateHelpSeparators = Regex("[^\\p{L}\\p{N}]+")

internal fun normalizeCertificateHelpSearch(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(certificateHelpMarks, "").trim()

private fun CertificateHelpEntry.matchesTokens(tokens: Set<String>): Boolean {
    val fields = listOf(title, guidance, keywords).map(::normalizeCertificateHelpSearch)
    return tokens.all { token -> fields.any { field -> field.contains(token) } }
}

// Match the tokenizer's Unicode L/N categories, including supplementary code points and non-decimal numbers.
private fun String.hasCertificateHelpToken(): Boolean {
    var index = 0
    while (index < length) {
        val codePoint = codePointAt(index)
        val type = Character.getType(codePoint)
        if (Character.isLetterOrDigit(codePoint) ||
            type == Character.LETTER_NUMBER.toInt() || type == Character.OTHER_NUMBER.toInt()
        ) return true
        index += Character.charCount(codePoint)
    }
    return false
}

internal fun filterCertificateHelp(entries: List<CertificateHelpEntry>, query: String): List<CertificateHelpEntry> =
    when {
        !query.hasCertificateHelpToken() -> entries
        // Reject rather than truncate: ignoring trailing tokens would make ordering significant.
        query.length > MAX_CERTIFICATE_HELP_QUERY_LENGTH -> emptyList()
        else -> {
            val tokens = normalizeCertificateHelpSearch(query).split(certificateHelpSeparators)
                .filter(String::isNotEmpty).toSet()
            if (tokens.isEmpty()) entries else entries.filter { it.matchesTokens(tokens) }
        }
    }

/** null is a rejected paste: retain neither a partial query nor an invented token to keep it rejected. */
internal fun certificateHelpSavedQuery(raw: String): String? = when {
    raw.length <= SAVED_CERTIFICATE_HELP_QUERY_LIMIT -> raw
    !raw.hasCertificateHelpToken() -> ""
    else -> null
}

@Composable
internal fun ColumnScope.certificateHelpList() {
    var query by rememberSaveable { mutableStateOf<String?>("") }
    val entries = certificateHelpOrder.map { error ->
        CertificateHelpEntry(error, stringResource(error.helpTitleRes), stringResource(error.recoveryHintRes))
    }
    val matches = remember(entries, query) { query?.let { filterCertificateHelp(entries, it) }.orEmpty() }
    val tooLong = query == null || query.orEmpty().length > MAX_CERTIFICATE_HELP_QUERY_LENGTH
    val listState = rememberLazyListState()
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("certificate-help-list"),
        state = listState,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "search") {
            certificateHelpSearch(query) { next ->
                if (query != next) {
                    query = certificateHelpSavedQuery(next)
                    // Only edits reset the viewport; recreation restores the list alongside its filter.
                    listState.requestScrollToItem(0)
                }
            }
        }
        if (matches.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(
                        if (tooLong) R.string.wave25_cert_help_too_long else R.string.wave25_cert_help_empty,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("certificate-help-empty")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyLarge,
                    softWrap = true,
                )
            }
        }
        items(matches, key = { it.error.name }) { entry ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth()
                        .testTag("certificate-help-${entry.error.name}")
                        .semantics { heading() },
                    softWrap = true,
                )
                Text(
                    entry.guidance,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyLarge,
                    softWrap = true,
                )
            }
        }
    }
}

@Composable
private fun certificateHelpSearch(query: String?, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = query.orEmpty(),
            // Synchronization on focus loss is not a tap on the separate clear action.
            onValueChange = { if (it != query.orEmpty()) onQueryChange(it) },
            modifier = Modifier.fillMaxWidth().testTag("certificate-help-search"),
            label = { Text(stringResource(R.string.wave25_cert_help_search), softWrap = true) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            maxLines = 3,
        )
        if (query != "") {
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    onQueryChange("")
                },
                modifier = Modifier.fillMaxWidth().testTag("certificate-help-clear"),
            ) {
                Text(stringResource(R.string.wave25_cert_help_clear), softWrap = true)
            }
        }
    }
}
