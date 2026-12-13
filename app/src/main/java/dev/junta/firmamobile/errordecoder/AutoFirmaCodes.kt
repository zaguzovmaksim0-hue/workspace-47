package dev.junta.firmamobile.errordecoder

internal val legacyDecoder = PortalDecoder(::legacyIssue)
internal val storageDecoder = PortalDecoder { relayIssue(it, storage = true) }
internal val retrievalDecoder = PortalDecoder { relayIssue(it, storage = false) }
internal val triPhaseDecoder = PortalDecoder(::triPhaseIssue)

// ctt-gob-es/clienteafirma @ fe60ef3fdbae3c491e97c262a2179e2787b85776:
// afirma-windows-store/App1/ConstantsAfirmaMetro.cs. ERR-13 and ERR-17 both mean no selection.
private val legacy = mapOf(
    "ERR-00" to Issue.MISSING_OPERATION,
    "ERR-01" to Issue.UNSUPPORTED_OPERATION,
    "ERR-02" to Issue.MISSING_DATA,
    "ERR-03" to Issue.INVALID_XML,
    "ERR-04" to Issue.INVALID_CERTIFICATE,
    "ERR-05" to Issue.MISSING_REFERENCE,
    "ERR-06" to Issue.INVALID_REFERENCE,
    "ERR-07" to Issue.INVALID_DATA,
    "ERR-08" to Issue.MISSING_ENDPOINT,
    "ERR-09" to Issue.INVALID_ENDPOINT,
    "ERR-10" to Issue.UNSUPPORTED_FORMAT,
    "ERR-11" to Issue.CANCELLED,
    "ERR-12" to Issue.ENCODING,
    "ERR-13" to Issue.NO_SELECTION,
    "ERR-14" to Issue.SIGNATURE_FAILED,
    "ERR-15" to Issue.INVALID_TRANSFER_KEY,
    "ERR-16" to Issue.TRANSFER_PROTECTION,
    "ERR-17" to Issue.NO_SELECTION,
    "ERR-18" to Issue.DELIVERY_UNCERTAIN,
    "ERR-19" to Issue.CONFIGURATION,
    "ERR-20" to Issue.MISSING_VERSION,
)

private fun legacyCode(text: String): String? =
    text.substringBefore(":=").takeUnless { text == "$it:=" }

private fun legacyIssue(text: String): Issue? = legacy[legacyCode(text)]

// afirma-signature-{retriever,storage}/.../ErrorManager.java publish distinct subsets.
private val retrievalCodes = setOf("ERR-00", "ERR-01", "ERR-05", "ERR-06", "ERR-07", "ERR-20")
private val storageCodes = retrievalCodes + setOf("ERR-02", "ERR-18")

private fun relayIssue(text: String, storage: Boolean): Issue? {
    val allowed = if (storage) storageCodes else retrievalCodes
    return legacyCode(text)?.takeIf { it in allowed }?.let(legacy::get)
}

// afirma-server-triphase-signer/.../ErrorManager.java: unpadded ERR-n[:detailCode]: description.
// Never use the legacy table here. In particular, ERR-11 does NOT mean cancellation.
private val triPhase = mapOf(
    "ERR-1" to Issue.MISSING_OPERATION,
    "ERR-2" to Issue.MISSING_REFERENCE,
    "ERR-3" to Issue.MISSING_ALGORITHM,
    "ERR-4" to Issue.MISSING_FORMAT,
    "ERR-5" to Issue.MISSING_CERTIFICATE,
    "ERR-6" to Issue.INVALID_OPTIONS,
    "ERR-7" to Issue.INVALID_CERTIFICATE,
    "ERR-8" to Issue.UNSUPPORTED_FORMAT,
    "ERR-9" to Issue.PREPARATION_FAILED,
    "ERR-10" to Issue.SAVE_FAILED,
    "ERR-11" to Issue.UNSUPPORTED_OPERATION,
    "ERR-12" to Issue.FINALIZATION_FAILED,
    "ERR-13" to Issue.INVALID_SUBOPERATION,
    "ERR-14" to Issue.RETRIEVAL_FAILED,
    "ERR-15" to Issue.INVALID_SESSION,
    "ERR-16" to Issue.VERIFICATION_CODE_MISSING,
    "ERR-17" to Issue.VERIFICATION_CODE_FAILED,
    "ERR-18" to Issue.INTEGRITY_FAILED,
    "ERR-19" to Issue.INVALID_DATA,
    "ERR-20" to Issue.UNSUPPORTED_ALGORITHM,
    "ERR-21" to Issue.INPUT_REQUIRED,
)

private val triPhaseReply = Regex("""(ERR-[0-9]{1,2})(?:(?::[A-Za-z0-9_.-]+)?: .+)?""")

private fun triPhaseIssue(text: String): Issue? =
    triPhaseReply.matchEntire(text)?.let { triPhase[it.groupValues[1]] }
