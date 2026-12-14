package dev.junta.firmamobile.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSectionWindowTest {
    @Test fun theFirstFoldOffersRealServicesAndOtherTerritoriesStayClosed() {
        val national = PortalCatalogSectionKind.NATIONAL
        assertEquals(CatalogSectionWindow(2, true, false), catalogSectionWindow(national, 86, false, true, false))
        assertEquals(CatalogSectionWindow(86, true, true), catalogSectionWindow(national, 86, false, true, true))
        assertEquals(CatalogSectionWindow(0, true, false), catalogSectionWindow(national, 86, false, false, false))
        assertThrows(IllegalArgumentException::class.java) { catalogSectionWindow(national, -1, true, true, false) }
    }

    @Test fun noDeadDisclosuresAndNoClippedResultsForAnyKindOrListSize() {
        for (kind in PortalCatalogSectionKind.entries) {
            for (total in 0..192) {
                for (first in listOf(false, true)) {
                    val closed = catalogSectionWindow(kind, total, false, first, false)
                    val opened = catalogSectionWindow(kind, total, false, first, true)
                    val searched = catalogSectionWindow(kind, total, true, first, false)
                    assertTrue(closed.visibleCount in 0..total)
                    if (first && total > 0) assertTrue(closed.visibleCount > 0)
                    assertEquals(closed.visibleCount < total, closed.canToggle)
                    assertEquals(if (closed.canToggle) closed.visibleCount else 0, closed.previewCount)
                    assertTrue(opened.expanded)
                    assertEquals(total, opened.visibleCount)
                    assertFalse(searched.canToggle)
                    assertEquals(total, searched.visibleCount)
                    assertEquals(0, searched.previewCount)
                }
            }
        }
    }
}
