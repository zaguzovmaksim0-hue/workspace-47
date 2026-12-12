package dev.junta.firmamobile.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import java.net.URI

/** Compatibility for immediate string-only parents. Delayed producers must use CatalogSearchSink. */
private class LegacySearchBinding(initialText: String) {
    private var previousText = initialText
    private var pending: CatalogSearchUpdate? = null

    fun published(update: CatalogSearchUpdate) {
        pending = update
    }

    fun receive(text: String): CatalogSearchUpdate? {
        if (text == previousText) return null
        previousText = text
        val echo = pending?.takeIf { it.text == text }
        pending = null
        return echo ?: CatalogSearchUpdate(text, CatalogSearchClock.next(), external = true)
    }
}

internal class CatalogAddressController(
    private val state: MutableState<CatalogAddressSync>,
    private val publish: (CatalogSearchUpdate) -> Unit,
) {
    val input: CatalogAddressInput get() = state.value.input
    val suppressAddressOpening: Boolean get() = state.value.suppressAddressOpening

    fun edit(text: String) {
        // A controlled field can echo the retained text when a replacement is rejected.
        // Only a changed draft, an explicit paste or a clear may unlock the old address.
        val current = state.value
        if (text == current.input.text && (current.input.error != null || current.suppressAddressOpening)) return
        apply(current.edit(text, CatalogSearchClock.next()))
    }

    fun paste(text: CharSequence?) = apply(state.value.paste(text, CatalogSearchClock.next()))
    fun clear() = apply(state.value.clear(CatalogSearchClock.next()))
    fun resetSearch() = apply(state.value.resetSearch(CatalogSearchClock.next()))

    fun submit(): URI? {
        val result = state.value.submit(CatalogSearchClock.next())
        apply(result)
        return result.destination
    }

    private fun apply(result: CatalogAddressSync.Transition) {
        state.value = result.state
        result.search?.let(publish)
    }
}

@Composable
internal fun rememberSyncedCatalogAddressInput(
    state: PortalCatalogUiState,
    onSearchTextChange: (String) -> Unit,
): CatalogAddressController {
    val update = CatalogSearchUpdate(state.searchText, state.searchRevision, state.searchReset)
    val sink = onSearchTextChange as? CatalogSearchSink
    // A recreated screen must hydrate the latest producer input, not a replayed
    // catalog result computed before the previous screen disposed and reset.
    val current = sink?.latest ?: update
    val draft = remember { mutableStateOf(CatalogAddressSync.initial(current)) }
    val legacy = remember { LegacySearchBinding(state.searchText) }
    SideEffect {
        val incoming = if (sink != null) current else legacy.receive(state.searchText)
        incoming?.let { draft.value = draft.value.receive(it) }
    }
    return remember(draft, legacy, onSearchTextChange) {
        CatalogAddressController(draft) { event ->
            if (sink != null) {
                sink.publish(event)
            } else {
                legacy.published(event)
                onSearchTextChange(event.text)
            }
        }
    }
}
