package dev.junta.firmamobile.catalog

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics

/** Exact lazy-list position, independent of the accessibility scroll-axis encoding. */
internal val catalogViewportPositionKey = SemanticsPropertyKey<() -> CatalogViewportState.Position>(
    "CatalogViewportPosition",
)

internal fun Modifier.catalogViewportPosition(listState: LazyListState): Modifier = testTag("catalog-list").semantics {
    this[catalogViewportPositionKey] = {
        CatalogViewportState.Position(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }
}
