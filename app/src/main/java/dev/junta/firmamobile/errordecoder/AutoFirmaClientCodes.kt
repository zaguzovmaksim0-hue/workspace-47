package dev.junta.firmamobile.errordecoder

internal val desktopDecoder = PortalDecoder(::desktopIssue)
internal val androidDecoder = PortalDecoder(::androidIssue)

// ctt-gob-es/clienteafirma @ fe60ef3f: afirma-simple ProtocolInvocationLauncherErrorManager,
// SimpleErrorCode and ErrorCode. Coded responses start at protocol 4.1. Only known codes are listed.
private val oldDesktop = mapOf(
    "SAF_00" to Issue.FILE_UNREADABLE,
    "SAF_03" to Issue.INVALID_OPTIONS,
    "SAF_04" to Issue.UNSUPPORTED_OPERATION,
    "SAF_05" to Issue.SAVE_FAILED,
    "SAF_06" to Issue.UNSUPPORTED_FORMAT,
    "SAF_08" to Issue.CERTIFICATE_STORE,
    "SAF_09" to Issue.SIGNATURE_FAILED,
    "SAF_11" to Issue.DELIVERY_UNCERTAIN,
    "SAF_12" to Issue.TRANSFER_PROTECTION,
    "SAF_14" to Issue.NEWER_VERSION_REQUIRED,
    "SAF_15" to Issue.TRANSFER_PROTECTION,
    "SAF_16" to Issue.RETRIEVAL_FAILED,
    "SAF_18" to Issue.INVALID_CERTIFICATE,
    "SAF_19" to Issue.NO_MATCHING_CERTIFICATE,
    "SAF_28" to Issue.INVALID_PDF,
    "SAF_29" to Issue.INVALID_XML,
    "SAF_30" to Issue.INVALID_DATA,
    "SAF_33" to Issue.PDF_PASSWORD,
    "SAF_41" to Issue.NEWER_VERSION_REQUIRED,
    "SAF_46" to Issue.INVALID_SESSION,
    "SAF_52" to Issue.CERTIFICATE_LOCKED,
)

private val desktop = mapOf(
    "AF200301" to Issue.SAVE_FAILED,
    "AF200305" to Issue.SAVE_FAILED,
    "AF401100" to Issue.RETRIEVAL_FAILED,
    "AF401101" to Issue.RETRIEVAL_FAILED,
    "AF401102" to Issue.RETRIEVAL_FAILED,
    "AF401103" to Issue.RETRIEVAL_FAILED,
    "AF401104" to Issue.RETRIEVAL_FAILED,
    "AF401105" to Issue.RETRIEVAL_FAILED,
    "AF401106" to Issue.TIMEOUT,
    "AF401107" to Issue.TIMEOUT,
    "AF401108" to Issue.TIMEOUT,
    "AF401109" to Issue.TIMEOUT,
    "AF401110" to Issue.TIMEOUT,
    "AF401111" to Issue.TIMEOUT,
    "AF401200" to Issue.DELIVERY_UNCERTAIN,
    "AF401201" to Issue.DELIVERY_UNCERTAIN,
    "AF500001" to Issue.CANCELLED,
    "AF500005" to Issue.NEWER_VERSION_REQUIRED,
    "AF501001" to Issue.NO_MATCHING_CERTIFICATE,
    "AF502001" to Issue.NO_MATCHING_CERTIFICATE,
    "AF504001" to Issue.NO_MATCHING_CERTIFICATE,
    "AF600002" to Issue.UNSUPPORTED_OPERATION,
)

private fun desktopIssue(text: String): Issue? = when {
    text == "CANCEL" -> Issue.CANCELLED
    text.startsWith("SAF_") -> oldDesktop[text.substringBefore(": ")]
    text.startsWith("err-11:=") -> wrappedIssue(text, cancelled = true)
    text.startsWith("err-00:=") -> wrappedIssue(text, cancelled = false)
    else -> desktop[text]
}

private fun wrappedIssue(text: String, cancelled: Boolean): Issue? {
    val code = text.substringAfter(":=").substringBefore(" - ")
    return desktop[code]?.takeIf { (it == Issue.CANCELLED) == cancelled }
}

// ctt-gob-es/firma-android, afirma-ui-android/.../errors/{CommunicationErrors,ErrorCategory}.java
private fun androidIssue(text: String): Issue? = when (text.substringBefore(" - ")) {
    "AA401100", "AA401101" -> Issue.RETRIEVAL_FAILED
    "AA401200" -> Issue.DELIVERY_UNCERTAIN
    else -> null
}
