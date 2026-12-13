package dev.junta.firmamobile.storagehygiene

import dev.junta.firmamobile.ui.withPreviewTempFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TemporaryStorageReviewTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun cleanupDefersToOwnerAndNeverDeletesActivePreviewsOrSavedReceipts() {
        val cache = folder.newFolder("cache")
        val scratch = File(cache, "pdf-preview-123.tmp").apply { writeText("temporary") }
        val receipt = File(cache, "justificante.pdf").apply { writeText("saved") }
        withPreviewTempFile(cache) { active ->
            active.writeText("active")
            assertTrue(reviewTemporaryStorage(cache) is CachePlan)
            cleanOrphanedPreviews(cache)
            assertEquals("active", active.readText())
            assertEquals("saved", receipt.readText())
            assertFalse(scratch.exists())
        }
    }

    @Test
    fun lockedAndUnrecognisedNamesPreventAPreviewSweep() {
        val cache = folder.newFolder("cache")
        val scratch = File(cache, "pdf-preview-123.tmp").apply { writeText("temporary") }
        listOf(".lock", "pdf-preview-123.tmp.lock", "pdf-preview-other.tmp").forEach {
            val marker = File(cache, it).apply { writeText("marker") }
            assertTrue(cleanOrphanedPreviews(cache) is CacheReview.Unavailable)
            assertTrue(scratch.exists())
            assertTrue(marker.delete())
        }
    }
}
