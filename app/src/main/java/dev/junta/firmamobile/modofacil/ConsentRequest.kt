package dev.junta.firmamobile.modofacil

import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.util.Locale

/** Facts from the adapter, not a guess based on a filename, hash length or portal description. */
internal enum class Payload { DOCUMENT, CHALLENGE, DIGEST, UNAVAILABLE }

internal data class ConsentEvidence(
    val payload: Payload = Payload.UNAVAILABLE,
    val externalCaller: Boolean = false,
    val delegated: Boolean = false,
    val legacySha1: Boolean = false,
    val compatibilityUnverified: Boolean = false,
    val saveOnDevice: Boolean = false,
    val batchItems: Int? = null,
    val providedDigestItems: Int = 0,
)

/**
 * Presentation only. Pass the controller's source and result endpoint separately, never a
 * guessed owner, display name or callback URI as the caller. For an external prompt set
 * externalCaller even if another site is open. The address parser does not establish trust.
 *
 * Pass saveOnDevice for a local file transfer (the prepared operation can still be "sign").
 * The storage service then gets a status, not the signature. Raw input is not retained.
 */
internal class ConsentRequest(
    sourceOrigin: String?,
    destination: String?,
    operation: String?,
    format: String? = null,
    val evidence: ConsentEvidence = ConsentEvidence(),
) {
    val caller = if (evidence.externalCaller) null else endpoint(sourceOrigin)
    val recipient = endpoint(destination)
    val action = when (token(operation)) {
        "sign" -> if (evidence.saveOnDevice) Action.SAVE else Action.SIGN
        "signandsave" -> Action.SAVE
        "cosign" -> Action.COSIGN
        "countersign" -> Action.COUNTERSIGN
        "batch" -> Action.BATCH
        "selectcert", "select_certificate" -> Action.SELECT
        "clientauth", "client_tls_auth" -> Action.LOGIN
        else -> Action.UNKNOWN
    }
    val family = if (format == null) Family.ABSENT else families[token(format)] ?: Family.UNRECOGNIZED
    val digest = family.precomputed || evidence.payload == Payload.DIGEST
    val batchCount = evidence.batchItems?.takeIf { it in 1..MAX_REVIEW_ITEMS }

    fun card(locale: Locale): ConsentCard = summarize(this, locale)
}

internal enum class Action(val text: Phrase) {
    SIGN(Phrase.SIGN), SAVE(Phrase.SAVE), COSIGN(Phrase.COSIGN), COUNTERSIGN(Phrase.COUNTERSIGN),
    BATCH(Phrase.BATCH), SELECT(Phrase.SELECT), LOGIN(Phrase.LOGIN), UNKNOWN(Phrase.UNKNOWN_OPERATION);

    val certificateOnly get() = this == SELECT || this == LOGIN
    val individualSignature get() = this == SIGN || this == COSIGN || this == COUNTERSIGN || this == SAVE
}

internal enum class Family(val text: Phrase) {
    CADES(Phrase.DATA), XADES(Phrase.XML), PADES(Phrase.PDF), INVOICE(Phrase.INVOICE),
    DIGEST(Phrase.DATA), LEGACY_DIGEST(Phrase.DATA), BATCH(Phrase.BATCH),
    ABSENT(Phrase.UNKNOWN_FORMAT), UNRECOGNIZED(Phrase.UNKNOWN_FORMAT);

    val precomputed get() = this == DIGEST || this == LEGACY_DIGEST
}

// Exact labels from native, delegated and profile-based signing. Never echo an unknown suffix.
private val families = buildMap {
    for (family in listOf(Family.CADES, Family.XADES, Family.PADES)) {
        val name = family.name.lowercase(Locale.ROOT)
        put(name, family)
        put(name + "tri", family)
        put("$name triphase", family)
    }
    for (mode in listOf("attached", "detached")) {
        put("cades · $mode", Family.CADES)
        put("cades · co-sign · $mode", Family.CADES)
    }
    for (hash in listOf("sha-256", "sha-384", "sha-512")) {
        put("cades · precomputed $hash · detached", Family.DIGEST)
    }
    put("cades · precomputed sha-1 · detached", Family.LEGACY_DIGEST)
    for (mode in listOf("detached", "enveloping", "enveloped", "externally_detached")) {
        put("xades · $mode", Family.XADES)
    }
    put("pdf · pades · etsi.cades.detached", Family.PADES)
    put("pdf · pades · adbe.pkcs7.detached", Family.PADES)
    put("facturae", Family.INVOICE)
    put("facturaetri", Family.INVOICE)
    put("facturae · xades-epes 3.1", Family.INVOICE)
    put("batch", Family.BATCH)
}

private const val MAX_TOKEN = 64
private const val MAX_REVIEW_ITEMS = 128
private const val MAX_HOST = 84
private const val HTTPS_PORT = 443
private const val SCHEME = "https://"
private const val ASCII_FIRST = 33
private const val ASCII_LAST = 126

private fun token(value: String?): String? =
    value?.takeIf { it.length <= MAX_TOKEN }?.lowercase(Locale.ROOT)

private fun endpoint(value: String?): String? {
    if (value == null || value.length > PublicBrowserAddress.MAX_USER_INPUT_LENGTH) return null
    val url = when {
        value.any { it.code !in ASCII_FIRST..ASCII_LAST } -> null
        value.startsWith(SCHEME, ignoreCase = true) -> value
        value.none { it in "/?#" } -> SCHEME + value
        else -> null
    }
    return url?.let(PublicBrowserAddress::parseNavigation)?.let { uri ->
        val host = uri.host.lowercase(Locale.ROOT)
        when {
            host.length > MAX_HOST || host.split('.').any { it.startsWith("xn--") } -> null
            uri.port == -1 || uri.port == HTTPS_PORT -> host
            else -> "$host:${uri.port}"
        }
    }
}
