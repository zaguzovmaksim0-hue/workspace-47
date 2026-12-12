package dev.junta.firmamobile.catalog

import java.net.URI
import java.util.concurrent.atomic.AtomicLong

internal const val CATALOG_SEARCH_CHARS = 160

/** Only the search mirror is bounded here, never the editor or the requested URI.
 * Keep the full-length marker so even a second restoration suppresses opening a clipped link. */
internal fun String.boundedCatalogQuery(): String {
    val prefix = take(CATALOG_SEARCH_CHARS)
    return if (prefix.length == CATALOG_SEARCH_CHARS && prefix.last().isHighSurrogate()) {
        prefix.dropLast(1) + "…"
    } else prefix
}

// The @ in a standalone Cl@ve token is part of a public service name. This
// exception is only for classifying search text, never for parsing an address.
private val claveServiceWord = Regex(
    """(?:^|[ \p{Z}¿¡«“"])cl@ve(?=$|[ \p{Z}?!»”"])""",
    RegexOption.IGNORE_CASE,
)

/** One process-local clock orders UI edits and explicit VM resets before async computation. */
internal object CatalogSearchClock {
    private val clock = AtomicLong()
    fun next(): Long = clock.incrementAndGet()
}

internal data class CatalogSearchUpdate(val text: String, val revision: Long, val external: Boolean) {
    override fun toString() = "CatalogSearchUpdate(revision=$revision, external=$external)"
}

/** The public screen retains its String callback; the production sink carries event identity. */
internal interface CatalogSearchSink : (String) -> Unit {
    fun publish(update: CatalogSearchUpdate)
    val latest: CatalogSearchUpdate? get() = null
}

/** Pure transient reducer. No pending queue, string matching, clock reads, or persisted URL. */
internal class CatalogAddressSync private constructor(
    val input: CatalogAddressInput,
    val revision: Long,
    val suppressAddressOpening: Boolean,
) {
    // Every local edit (even an address-only edit) advances the watermark before
    // publishing. A newer event is authoritative, including a search computed
    // before this composition was created; older/equal events are acknowledgements.
    fun receive(update: CatalogSearchUpdate): CatalogAddressSync =
        if (update.revision > revision) initial(update) else this

    fun edit(value: String, revision: Long) = change(input.edit(value), revision)

    fun paste(value: CharSequence?, revision: Long): Transition {
        val pasted = input.paste(value)
        // This field also searches for services. Pasting a service name should feel
        // like typing it, without treating a malformed link as a search phrase.
        val plainQuery = pasted.error == CatalogAddressInput.Error.INVALID &&
            pasted.text.length <= CATALOG_SEARCH_CHARS && pasted.text.any(Char::isLetter) &&
            pasted.text.replace(claveServiceWord, "clave").none { it.isISOControl() || it in ".:/\\@#=&" }
        return change(if (plainQuery) pasted.edit(pasted.text) else pasted, revision)
    }

    fun clear(revision: Long): Transition {
        val next = input.clear()
        if (next === input) return Transition(this)
        return transition(next, revision, "".takeIf { input.text.isNotEmpty() })
    }

    fun resetSearch(revision: Long): Transition {
        val next = if (looksLikeCatalogAddress(input.text)) input else input.clear()
        return transition(next, revision, "", suppressAddressOpening && next === input)
    }

    fun submit(revision: Long): Transition {
        if (revision <= this.revision || suppressAddressOpening || input.opening) return Transition(this)
        val submission = input.submit()
        return Transition(CatalogAddressSync(submission.state, revision, false), destination = submission.destination)
    }

    private fun change(next: CatalogAddressInput, revision: Long): Transition {
        if (next === input) return Transition(this)
        val search = when {
            !looksLikeCatalogAddress(next.text) -> next.text.boundedCatalogQuery()
            !looksLikeCatalogAddress(input.text) -> ""
            else -> null
        }
        return transition(next, revision, search)
    }

    private fun transition(
        next: CatalogAddressInput,
        revision: Long,
        search: String?,
        suppressOpening: Boolean = false,
    ): Transition = if (revision <= this.revision) {
        Transition(this)
    } else {
        Transition(
            CatalogAddressSync(next, revision, suppressOpening),
            search?.let { CatalogSearchUpdate(it, revision, external = false) },
        )
    }

    class Transition(
        val state: CatalogAddressSync,
        val search: CatalogSearchUpdate? = null,
        val destination: URI? = null,
    )

    companion object {
        fun initial(update: CatalogSearchUpdate): CatalogAddressSync {
            val text = update.text.boundedCatalogQuery()
            return CatalogAddressSync(
                CatalogAddressInput.empty().edit(text),
                update.revision,
                text.length == CATALOG_SEARCH_CHARS && looksLikeCatalogAddress(text),
            )
        }
    }
}

internal fun looksLikeCatalogAddress(text: String): Boolean {
    val value = text.trim()
    return value.startsWith("http://", ignoreCase = true) ||
        value.startsWith("https://", ignoreCase = true) ||
        (!value.contains("://") && value.contains('.') && !value.contains(' '))
}
