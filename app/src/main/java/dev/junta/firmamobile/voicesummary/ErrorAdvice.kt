package dev.junta.firmamobile.voicesummary

import dev.junta.firmamobile.errordecoder.Issue
import dev.junta.firmamobile.errordecoder.NextStep

/** Keep the decoder's safety action even when several technical reasons share one short explanation. */
internal fun Issue.voiceAdvice(): VoiceText = when (this) {
    Issue.DELIVERY_UNCERTAIN -> VoiceText.DELIVERY_UNCERTAIN
    Issue.SIGNATURE_FAILED -> VoiceText.SIGNATURE_FAILED
    Issue.TIMEOUT -> VoiceText.TIMEOUT
    else -> recovery[nextStep] ?: VoiceText.RECOVER_STOP_AND_VERIFY
}

private val recovery = mapOf(
    NextStep.STOP_AND_VERIFY to VoiceText.RECOVER_STOP_AND_VERIFY,
    NextStep.CHECK_RECEIPT to VoiceText.RECOVER_CHECK_RECEIPT,
    NextStep.CONTACT_PORTAL to VoiceText.RECOVER_CONTACT_PORTAL,
    NextStep.REVIEW_DOCUMENT to VoiceText.RECOVER_REVIEW_DOCUMENT,
    NextStep.REVIEW_CERTIFICATE to VoiceText.RECOVER_REVIEW_CERTIFICATE,
    NextStep.REVIEW_REQUEST to VoiceText.RECOVER_REVIEW_REQUEST,
    NextStep.CHECK_COPY to VoiceText.RECOVER_CHECK_COPY,
    NextStep.KEEP_ORIGINAL to VoiceText.RECOVER_KEEP_ORIGINAL,
    NextStep.LEAVE_CANCELLED to VoiceText.RECOVER_LEAVE_CANCELLED,
    NextStep.CHECK_VERSION to VoiceText.RECOVER_CHECK_VERSION,
    NextStep.UNLOCK_HELP to VoiceText.RECOVER_UNLOCK_HELP,
    NextStep.CHECK_ID to VoiceText.RECOVER_CHECK_ID,
    NextStep.CHECK_SUPPORT to VoiceText.RECOVER_CHECK_SUPPORT,
    NextStep.UPGRADE_CLAVE to VoiceText.RECOVER_UPGRADE_CLAVE,
    NextStep.WAIT_FOR_SERVICE to VoiceText.RECOVER_WAIT_FOR_SERVICE,
    NextStep.WAIT_FOR_RESET to VoiceText.RECOVER_WAIT_FOR_RESET,
    NextStep.CHECK_LAST_PIN to VoiceText.RECOVER_CHECK_LAST_PIN,
    NextStep.CHECK_LOGIN to VoiceText.RECOVER_CHECK_LOGIN,
    NextStep.END_SESSIONS to VoiceText.RECOVER_END_SESSIONS,
    NextStep.ORIGINAL_DEVICE to VoiceText.RECOVER_ORIGINAL_DEVICE,
    NextStep.CHECK_REQUEST to VoiceText.RECOVER_CHECK_REQUEST,
    NextStep.CHECK_FNMT to VoiceText.RECOVER_CHECK_FNMT,
    NextStep.CHECK_ADDRESS to VoiceText.RECOVER_CHECK_ADDRESS,
    NextStep.CHECK_CONNECTION to VoiceText.RECOVER_CHECK_CONNECTION,
    NextStep.STOP_AT_SITE to VoiceText.RECOVER_STOP_AT_SITE,
)
