package dev.junta.firmamobile.catalog

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogLayoutPolicyTest {
    @Test fun regionPickerBoundarySeparatesPortraitCompactLandscapeAndWideLandscape() {
        assertEquals(
            RegionPickerLayout(sideBySide = false, showDragHandle = true),
            RegionPickerLayout.resolve(isLandscape = false, screenWidthDp = 840),
        )
        assertEquals(
            RegionPickerLayout(sideBySide = false, showDragHandle = false),
            RegionPickerLayout.resolve(isLandscape = true, screenWidthDp = 599),
        )
        assertEquals(
            RegionPickerLayout(sideBySide = true, showDragHandle = false),
            RegionPickerLayout.resolve(isLandscape = true, screenWidthDp = 600),
        )
    }

    @Test fun regionPickerRejectsSideBySideWithDragHandle() {
        assertThrows(IllegalArgumentException::class.java) {
            RegionPickerLayout(sideBySide = true, showDragHandle = true)
        }
    }

    @Test fun seededRegionPickerLayoutNeverCombinesSideBySideAndDragHandle() {
        val random = Random(0xA361)
        repeat(1_200) {
            val landscape = random.nextBoolean()
            val widthDp = random.nextInt(240, 1_400)
            val layout = RegionPickerLayout.resolve(landscape, widthDp)
            assertEquals(!landscape, layout.showDragHandle)
            if (!landscape) assertFalse(layout.sideBySide)
            if (layout.sideBySide) {
                assertFalse(layout.showDragHandle)
                assertTrue(RegionPickerLayout.resolve(isLandscape = true, screenWidthDp = widthDp + 1).sideBySide)
            }
        }
    }

    @Test fun catalogSearchSlotsKeepClearAndPasteMutuallyExclusiveAcrossModes() {
        assertEquals(
            CatalogSearchSlotLayout(showTrailingActions = false, showSiblingClear = false, showCompactPaste = true),
            CatalogSearchSlotLayout.resolve(compact = true, hasText = false, hasError = false),
        )
        assertEquals(
            CatalogSearchSlotLayout(showTrailingActions = false, showSiblingClear = true, showCompactPaste = true),
            CatalogSearchSlotLayout.resolve(compact = true, hasText = false, hasError = true),
        )
        assertEquals(
            CatalogSearchSlotLayout(showTrailingActions = false, showSiblingClear = true, showCompactPaste = false),
            CatalogSearchSlotLayout.resolve(compact = true, hasText = true, hasError = false),
        )
        assertEquals(
            CatalogSearchSlotLayout(showTrailingActions = true, showSiblingClear = false, showCompactPaste = false),
            CatalogSearchSlotLayout.resolve(compact = false, hasText = true, hasError = true),
        )
    }

    @Test fun catalogSearchSlotLayoutRejectsDuplicateActionSlots() {
        assertThrows(IllegalArgumentException::class.java) {
            CatalogSearchSlotLayout(showTrailingActions = true, showSiblingClear = true, showCompactPaste = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CatalogSearchSlotLayout(showTrailingActions = true, showSiblingClear = false, showCompactPaste = true)
        }
    }

    @Test fun seededCatalogSearchSlotsGuaranteeSingleClearOwner() {
        val random = Random(0xC47A)
        repeat(1_200) {
            val compact = random.nextBoolean()
            val hasText = random.nextBoolean()
            val hasError = random.nextBoolean()
            val slots = CatalogSearchSlotLayout.resolve(compact, hasText, hasError)
            assertFalse(slots.showTrailingActions && slots.showSiblingClear)
            assertFalse(slots.showTrailingActions && slots.showCompactPaste)
            if (hasText || hasError) {
                val clearOwners = (if (slots.showTrailingActions) 1 else 0) + (if (slots.showSiblingClear) 1 else 0)
                assertEquals(1, clearOwners)
            }
            assertEquals(compact && !hasText, slots.showCompactPaste)
        }
    }
}
