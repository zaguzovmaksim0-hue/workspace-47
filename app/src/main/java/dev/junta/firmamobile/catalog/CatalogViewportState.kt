package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic

/** Process-local UI metadata, never written to preferences or saved instance state. */
class CatalogViewportState {
    internal data class Context(
        val query: String,
        val filter: PortalCatalogFilter,
        val regionScope: PortalCatalogRegionScope,
        val selectedRegion: PortalRegionCode,
        val topic: CatalogTopic? = null,
        val verifiedOnly: Boolean = false,
    )

    internal data class Anchor(val key: String, val offset: Int) {
        fun resolve(keys: List<String>): Position {
            val index = keys.indexOf(key)
            return if (index < 0) Position(0, 0) else Position(index, offset)
        }
    }

    internal data class Position(val index: Int, val offset: Int)
    internal data class Snapshot(val anchor: Anchor, val expanded: Set<String>)
    internal class Session(val context: Context, val restore: Snapshot?)

    private var active: Session? = null
    private var saved: Snapshot? = null

    internal fun peek(context: Context): Snapshot? =
        saved.takeIf { active?.context == context }

    /** A new composition/context consumes the previous anchor exactly once. */
    internal fun begin(context: Context): Session {
        val session = Session(context, peek(context))
        active = session
        saved = null
        return session
    }

    internal fun record(session: Session, anchor: Anchor, expanded: Set<String>) {
        if (active === session) saved = Snapshot(anchor, expanded.toSet())
    }
}
