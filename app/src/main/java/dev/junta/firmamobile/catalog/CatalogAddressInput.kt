package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.net.URI

/** Transient address draft, not a favorite, history item or trust entry.
 * Keep it outside a lazy list item, but never in a saved-state bundle. */
internal class CatalogAddressInput private constructor(
    val text: String,
    val error: Error?,
    val opening: Boolean,
) {
    enum class Error { EMPTY, INVALID, TOO_LONG, CLIPBOARD_EMPTY }

    // The draft is immutable. Reuse its parsed URI for preview, validation and
    // submit instead of reparsing the same string during each recomposition.
    private class Resolution(val target: URI?, val error: Error?) {
        init {
            require((target == null) != (error == null))
        }
    }

    private val resolution by lazy { resolve(text) }
    val destination: URI?
        get() = if (opening || error == Error.TOO_LONG || error == Error.CLIPBOARD_EMPTY) null else resolution.target
    val canSubmit: Boolean get() = !opening && text.isNotBlank() && error != Error.TOO_LONG && error != Error.CLIPBOARD_EMPTY
    val showClearAction: Boolean get() = text.isNotEmpty()
    val allowsSuggestions: Boolean
        get() = !opening && error == null && text.length <= CATALOG_SEARCH_CHARS &&
            destination == null && !looksLikeCatalogAddress(text)
    val hostPreview: String? get() = destination?.let {
        if (it.port == -1 || it.port == HTTPS_PORT) it.host else "${it.host}:${it.port}"
    }

    fun edit(value: String): CatalogAddressInput = when {
        opening -> this
        value.length > MAX_INPUT_CHARS -> CatalogAddressInput(text, Error.TOO_LONG, false)
        else -> CatalogAddressInput(value, null, false)
    }

    fun paste(value: CharSequence?): CatalogAddressInput {
        if (opening) return this
        if (value == null) return CatalogAddressInput(text, Error.CLIPBOARD_EMPTY, false)
        // Never turn the first part of a long clipboard value into a different URL.
        if (value.length > MAX_INPUT_CHARS) return CatalogAddressInput(text, Error.TOO_LONG, false)
        if (value.isBlank()) return CatalogAddressInput(text, Error.CLIPBOARD_EMPTY, false)
        val draft = edit(value.toString().trim())
        return if (draft.destination == null) CatalogAddressInput(draft.text, draft.resolution.error, false) else draft
    }

    fun clear(): CatalogAddressInput = if (opening) this else empty()

    /** A button and IME action share this one-shot transition. No URL is logged
     * or stored; the owning screen immediately leaves after accepting the URI. */
    fun submit(): Submission {
        if (opening) return Submission(this, null)
        val target = destination
        if (target == null) return Submission(CatalogAddressInput(text, error ?: resolution.error, false), null)
        return Submission(CatalogAddressInput(text, null, true), target)
    }

    override fun toString() = "CatalogAddressInput(hasText=${text.isNotEmpty()}, error=$error, opening=$opening)"

    class Submission(val state: CatalogAddressInput, val destination: URI?) {
        override fun toString() = "CatalogAddressSubmission(accepted=${destination != null})"
    }

    companion object {
        const val EXAMPLE_HOST = "sede.agenciatributaria.gob.es"
        const val MAX_INPUT_CHARS = PublicBrowserAddress.MAX_USER_INPUT_LENGTH
        private const val HTTPS_PORT = 443
        private val explicitScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
        fun empty() = CatalogAddressInput("", null, false)
        private fun candidate(raw: String): String {
            val text = raw.trim()
            // Do not upgrade an explicit http:// URL, decode query tokens or
            // treat pasted text as a search query. Bare public hosts use HTTPS.
            return if (explicitScheme.containsMatchIn(text)) text else "https://$text"
        }
        private fun resolve(raw: String): Resolution {
            val address = candidate(raw)
            val parsed = PublicBrowserAddress.parseNavigation(address)
            // A short Unicode draft can outgrow the same budget on the wire. Explain
            // that limit instead of reporting a bad address or opening a prefix.
            val encoded = parsed?.toASCIIString()
            val error = when {
                raw.isBlank() -> Error.EMPTY
                raw.length > MAX_INPUT_CHARS || address.length > MAX_INPUT_CHARS ||
                    (encoded?.length ?: 0) > MAX_INPUT_CHARS -> Error.TOO_LONG
                encoded == null || PublicBrowserAddress.parseNavigation(encoded) == null -> Error.INVALID
                else -> null
            }
            return Resolution(parsed.takeIf { error == null }, error)
        }
    }
}
