package dev.junta.firmamobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R

private const val MAX_LEGAL_TITLE_LENGTH = 180

private val legalTitleResources = mapOf(
    "legal/privacy.txt" to R.string.legal_privacy,
    "legal/about.txt" to R.string.legal_about,
    "legal/project-license.txt" to R.string.legal_title_project_license,
    "legal/project-notice.txt" to R.string.legal_title_project_notice,
    "legal/components.txt" to R.string.legal_title_components,
    "legal/upstream/Apache-2.0.txt" to R.string.legal_title_apache,
    "legal/upstream/onest-OFL.txt" to R.string.legal_title_onest,
    "legal/upstream/instrument-serif-OFL.txt" to R.string.legal_title_instrument_serif,
    "legal/upstream/liberation-LICENSE.txt" to R.string.legal_title_liberation,
    "legal/upstream/pdfbox-LICENSE.txt" to R.string.legal_title_pdfbox_license,
    "legal/upstream/pdfbox-NOTICE.txt" to R.string.legal_title_pdfbox_notice,
    "legal/upstream/slf4j-LICENSE.txt" to R.string.legal_title_slf4j,
    "legal/upstream/stax2-BSD-2-Clause.txt" to R.string.legal_title_stax2,
    "legal/upstream/google-sdk-terms.txt" to R.string.legal_title_google_sdk,
)

@Composable
internal fun LegalDocument.localizedTitle(): String {
    val resource = legalTitleResources[asset]
    return if (resource != null) {
        stringResource(resource)
    } else {
        readableLegalTitle(title) ?: stringResource(R.string.legal_licenses)
    }
}

internal fun readableLegalTitle(title: String): String? = title.takeIf { it.isSafeLegalTitle() }?.trim()

private fun String.isSafeLegalTitle(): Boolean =
    length <= MAX_LEGAL_TITLE_LENGTH && isNotBlank() && none {
        it.isISOControl() || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR
    }
