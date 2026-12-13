package dev.junta.firmamobile.ui.browseraddons

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.domainverify.SpanishDomainCheck
import dev.junta.firmamobile.domainverify.SpanishDomainVerifier
import dev.junta.firmamobile.errordecoder.ErrorSource
import dev.junta.firmamobile.errordecoder.Issue
import dev.junta.firmamobile.errordecoder.decodePortalError
import dev.junta.firmamobile.errordecoder.NextStep
import dev.junta.firmamobile.errordecoder.decodeSiteTlsFailure
import dev.junta.firmamobile.errordecoder.decodeWebViewFailure
import java.net.URI

/** A directory hint has no effect on navigation, credential selection, or signing trust. */
internal fun directoryLabel(url: String): Int = when (SpanishDomainVerifier.inspect(url)) {
    is SpanishDomainCheck.Listed -> R.string.v15_portal_listed
    SpanishDomainCheck.Unverified.INTERNATIONALIZED_HOST -> R.string.v15_portal_idn
    else -> R.string.v15_portal_unlisted
}

@Composable
internal fun AddressDirectoryHint(destination: URI) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.catalog_address_destination, destination.rawAuthority)
    val message = stringResource(directoryLabel(destination.toString()))
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("portal-directory-hint"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, Modifier.testTag("catalog-address-host"), style = MaterialTheme.typography.labelLarge)
            Text(
                message, modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
        }
    }
}

/** The owner exposes a proven main-frame timeout, but not every platform-specific error number.
 * Never guess a certificate defect, address, or HTTP status from a broad failure category.
 */
internal fun diagnosticLabel(error: BrowserErrorCode, code: Int?): Int? {
    if (code == null) return when (error) {
        BrowserErrorCode.SSL_ERROR -> R.string.v15_portal_error_secure
        BrowserErrorCode.NETWORK_ERROR -> R.string.v15_portal_error_network
        else -> null
    }
    val issue = when (error) {
        BrowserErrorCode.SSL_ERROR -> decodeSiteTlsFailure(code)
        BrowserErrorCode.NETWORK_ERROR -> decodeWebViewFailure(code, isForMainFrame = true)
        else -> null
    } ?: return null
    return issue.adviceLabel()
}

private fun Issue.adviceLabel(): Int = when (this) {
    Issue.SITE_EXPIRED -> R.string.v15_portal_error_expired
    Issue.SITE_MISMATCH -> R.string.v15_portal_error_mismatch
    Issue.REDIRECT_LOOP -> R.string.v15_portal_error_redirect
    else -> when (nextStep) {
        NextStep.STOP_AT_SITE -> R.string.v15_portal_error_secure
        NextStep.CHECK_ADDRESS -> R.string.v15_portal_error_address
        NextStep.CHECK_CONNECTION -> R.string.v15_portal_error_network
        NextStep.CHECK_RECEIPT -> R.string.v15_portal_error_receipt
        NextStep.CHECK_LOGIN -> R.string.v15_portal_error_login
        else -> detailLabel(nextStep)
    }
}

private fun detailLabel(step: NextStep) = when (step) {
    NextStep.REVIEW_CERTIFICATE -> R.string.v15_portal_error_certificate
    NextStep.REVIEW_DOCUMENT, NextStep.KEEP_ORIGINAL -> R.string.v15_portal_error_document
    NextStep.CHECK_VERSION -> R.string.v15_portal_error_version
    NextStep.CHECK_COPY, NextStep.STOP_AND_VERIFY -> R.string.v15_portal_error_receipt
    NextStep.LEAVE_CANCELLED -> R.string.v15_portal_error_cancelled
    else -> R.string.v15_portal_error_help
}

private const val MAX_LOOKUP = 48
private val codeShape = Regex("""ERR-[0-9]{1,2}|SAF_[0-9]{2}|(?:ERROR|SSL)_[A-Z_]+""")

/**
 * Explicit lookup only. Never infer a source from a message: independent protocols reuse codes.
 * For example, ERR-11 may mean cancellation OR an unsupported procedure.
 */
internal fun exactCodeHint(input: String): Int? {
    if (input.length > MAX_LOOKUP || !codeShape.matches(input)) return null
    val outcomes = ErrorSource.entries.map { decodePortalError(it, input) }.toSet() - Issue.UNKNOWN
    return when (outcomes.size) {
        0 -> null
        1 -> outcomes.single().adviceLabel()
        else -> R.string.v15_portal_error_ambiguous
    }
}

@Composable
internal fun LookupHint(input: String) {
    val label = exactCodeHint(input) ?: return
    Text(
        text = stringResource(label),
        modifier = Modifier.fillMaxWidth().testTag("portal-code-hint"),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}
