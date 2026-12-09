package dev.junta.firmamobile.afirma.external

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult

/** All displayed text comes from local resources, never from an incoming request. */
internal fun externalAfirmaMessage(result: ExternalAfirmaReceiveResult): Int? = when (result) {
    ExternalAfirmaReceiveResult.OFFERED -> null
    ExternalAfirmaReceiveResult.BUSY -> R.string.external_afirma_busy
    ExternalAfirmaReceiveResult.UNAVAILABLE -> R.string.wave15_afirma_unavailable
    ExternalAfirmaReceiveResult.INVALID_REQUEST -> R.string.external_afirma_invalid_request
    ExternalAfirmaReceiveResult.INDIRECT_RETRIEVAL_UNSUPPORTED -> R.string.wave15_afirma_download
    ExternalAfirmaReceiveResult.DESKTOP_WEBSOCKET_UNSUPPORTED -> R.string.external_afirma_websocket_unsupported
    ExternalAfirmaReceiveResult.SIGN_AND_SAVE_UNSUPPORTED -> R.string.external_afirma_signandsave_unsupported
    ExternalAfirmaReceiveResult.CERTIFICATE_FILTER_UNSUPPORTED -> R.string.wave15_afirma_certificate
    ExternalAfirmaReceiveResult.REQUEST_CONSTRAINT_UNSUPPORTED -> R.string.wave15_afirma_requirements
    ExternalAfirmaReceiveResult.CONFIRMATION_REQUIRED -> R.string.wave15_afirma_confirm
    ExternalAfirmaReceiveResult.UNSUPPORTED_REQUEST -> R.string.external_afirma_rejected
    ExternalAfirmaReceiveResult.REVIEW_FAILED -> R.string.wave15_afirma_review_failed
}
