package dev.junta.firmamobile.catalog

private const val FIRST_RESULTS = 2

private val collapsibleSectionKinds = setOf(
    PortalCatalogSectionKind.REGION,
    PortalCatalogSectionKind.NATIONAL,
    PortalCatalogSectionKind.OTHER_REGIONS,
)

/** A first-time visitor sees two real services, not a wall of closed headings. The same
 * count drives the lazy rows and the restore keys; search always shows every match. */
internal data class CatalogSectionWindow(val visibleCount: Int, val canToggle: Boolean, val expanded: Boolean) {
    val previewCount: Int get() = if (expanded) 0 else visibleCount
}

internal fun catalogSectionWindow(
    kind: PortalCatalogSectionKind,
    total: Int,
    searching: Boolean,
    previewFirst: Boolean,
    opened: Boolean,
): CatalogSectionWindow {
    require(total >= 0)
    val preview = if (previewFirst) FIRST_RESULTS else 0
    val collapsible = !searching && kind in collapsibleSectionKinds && total > preview
    val expanded = !collapsible || opened
    return CatalogSectionWindow(if (expanded) total else preview, collapsible, expanded)
}
