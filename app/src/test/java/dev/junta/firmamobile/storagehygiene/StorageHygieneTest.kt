package dev.junta.firmamobile.storagehygiene

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.FileTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageHygieneTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root by lazy { temporary.newFolder("cache").toPath() }
    private val idle = CacheOwnership { CacheUse.Idle(0) }

    private fun scan(ttl: Long = 100, quota: Long = 0) = StorageHygiene(root, CacheBudget(ttl, quota))

    private fun ready(usage: CacheOwnership = idle, quota: Long = 0) =
        scan(quota = quota).plan(NOW, usage) as CachePlan

    private fun file(name: String, age: Long = 100, size: Int = 5): Path {
        val target = root.resolve(name)
        Files.createDirectories(target.parent)
        Files.write(target, ByteArray(size))
        times(target, NOW - age, NOW - age)
        return target
    }

    @Test
    fun ttlIsInclusiveThenQuotaUsesLastReadOrWriteOrProducerUse() {
        file("expediente-2.part", 100)
        times(file("pdf-preview-1.tmp", 500), NOW - 20, NOW - 500)
        times(file("pdf-preview-2.tmp", 500), NOW - 500, NOW - 10)
        file("pdf-preview-3.tmp", 500)
        file("browser-documents/document-1.part", 99)
        val leases = CacheOwnership { CacheUse.Idle(if (it == "pdf-preview-3.tmp") NOW - 5 else 0) }
        val plan = ready(leases, 10)
        assertEquals(25L, plan.bytesBefore)
        assertEquals(10L, plan.bytesAfter)
        assertEquals(0L, plan.overBudgetBytes)
        assertEquals(
            listOf("expediente-2.part", "browser-documents/document-1.part", "pdf-preview-1.tmp"),
            plan.candidates.map { it.relativePath }
        )
        assertEquals(listOf(ReclaimReason.EXPIRED, ReclaimReason.LRU, ReclaimReason.LRU),
            plan.candidates.map { it.reason })
        assertEquals(5L, Files.size(root.resolve("expediente-2.part")))
    }

    @Test
    fun unknownActiveSavedAndFutureAreNotEvictedEvenUnderPressure() {
        (1..6).forEach { file("pdf-preview-$it.tmp") }
        file("expediente-7.part", -1)
        val usage = CacheOwnership {
            when (it) {
                "pdf-preview-1.tmp" -> CacheUse.Justificante
                "pdf-preview-2.tmp" -> CacheUse.Active
                "pdf-preview-3.tmp" -> null
                "pdf-preview-4.tmp" -> CacheUse.Idle(NOW + 1)
                "pdf-preview-5.tmp" -> CacheUse.Idle(-1)
                else -> CacheUse.Idle(0)
            }
        }
        val plan = ready(usage)
        assertEquals("pdf-preview-6.tmp", plan.candidates.single().relativePath)
        assertEquals(30L, plan.overBudgetBytes)
        assertEquals(30L, plan.bytesAfter)
        assertTrue(ready(CacheOwnership { null }).candidates.isEmpty())
    }

    @Test
    fun onlyRecognisedTemporaryNamesAtTheirOriginalLocationsEnterTheBudget() {
        val expected = listOf(
            "browser-documents/document-12.part", "expediente-3.part", "pdf-preview-12.tmp",
            "smart-upload/capture/$IDS/page-42.jpg", "smart-upload/work/$IDS/draft-4.pdf",
            "smart-upload/work/$IDS/input-3.bin", "smart-upload/work/$IDS/page-2.jpg",
            "smart-upload/work/$IDS/raster-1.jpg"
        )
        val others = listOf(
            "justificantes/pdf-preview-12.tmp", "browser-documents/justificante.pdf", "document-1.part",
            "smart-upload/pdf/$IDS/document.pdf", "smart-upload/work/page-2.jpg", "pdf-preview-x.tmp",
            "smart-upload/work/$IDS/document.pdf", "smart-upload/work/$IDS/draft-2.pdf.bak",
            "expediente-1.pdf", "pdf-preview-1.tmp.exe", "browser-documents/document-justificante.part"
        )
        (expected + others).reversed().forEach { file(it) }
        val seen = mutableListOf<String>()
        val plan = ready(CacheOwnership { seen.add(it); CacheUse.Idle(0) })
        assertEquals(expected, plan.candidates.map { it.relativePath })
        assertEquals(expected, seen.sorted())
        assertEquals(expected.size * 5L, plan.bytesBefore)
        assertEquals(0L, plan.bytesAfter)
        (expected + others).forEach { assertTrue(Files.exists(root.resolve(it))) }
    }

    @Test
    fun realJdkTemporaryNamesAreRecognizedAndRelievedQuotaInvalidatesAProposal() {
        val staging = Files.createDirectory(root.resolve("browser-documents"))
        val preview = java.io.File.createTempFile("pdf-preview-", ".tmp", root.toFile()).toPath()
        val stage = java.io.File.createTempFile("document-", ".part", staging.toFile()).toPath()
        val archive = Files.createTempFile(root, "expediente-", ".part")
        listOf(preview, stage, archive).forEach {
            Files.write(it, ByteArray(1))
            times(it, NOW - 5, NOW - 5)
        }
        val scan = scan(quota = 2)
        val proposal = (scan.plan(NOW, idle) as CachePlan).candidates.single()
        assertEquals("browser-documents/" + stage.fileName, proposal.relativePath)
        Files.delete(archive)
        assertFalse(scan.stillEligible(proposal, NOW, idle))
        assertTrue(Files.exists(stage))
    }

    @Test
    fun anyObservedLockIsLiveIncludingSidecarsAndWholeSubtreeLocks() {
        (1..4).forEach { file("pdf-preview-$it.tmp") }
        file("pdf-preview-1.tmp.lock")
        file(".pdf-preview-2.LCK")
        file("browser-documents/document-2.part")
        file("browser-documents.lock")
        file("smart-upload/work/$IDS/input-1.bin")
        file("smart-upload/work/$IDS/.lock")
        val plan = ready()
        assertEquals(listOf("pdf-preview-3.tmp", "pdf-preview-4.tmp"), plan.candidates.map { it.relativePath })
        assertEquals(20L, plan.overBudgetBytes)
        file("unknown-owner.lock")
        assertTrue(ready().candidates.isEmpty())
    }

    @Test
    fun aPartialOrUnavailableScanNeverReturnsAnEviction() {
        file("pdf-preview-1.tmp")
        file("pdf-preview-2.tmp")
        var checked = 0
        val result = scan().plan(NOW) {
            if (++checked == 2) throw IOException("Registry unavailable")
            CacheUse.Idle(0)
        }
        assertSame(CacheReview.Unavailable, result)
        assertSame(CacheReview.Unavailable, StorageHygiene(root.resolve("missing"), CacheBudget(1, 0)).plan(NOW, idle))
        assertThrows(IllegalArgumentException::class.java) { scan(ttl = 0) }
        assertThrows(IllegalArgumentException::class.java) { scan(quota = -1) }
        assertThrows(IllegalArgumentException::class.java) { scan().plan(-1, idle) }
        assertTrue(scan(Long.MAX_VALUE, Long.MAX_VALUE).plan(NOW, idle) is CachePlan)
    }

    @Test
    fun aPlanIsAdvisoryAndMustBeRecheckedAfterAChangeOfIdentityOrUsage() {
        val original = file("pdf-preview-5.tmp")
        val planner = scan()
        val proposed = ready().candidates.single()
        assertTrue(planner.stillEligible(proposed, NOW, idle))
        assertFalse(planner.stillEligible(proposed, NOW) { CacheUse.Active })
        assertFalse(planner.stillEligible(proposed, NOW) { CacheUse.Justificante })
        val lock = file("pdf-preview-5.tmp.lock")
        assertFalse(planner.stillEligible(proposed, NOW, idle))
        Files.delete(lock)
        Files.move(original, root.resolve("retained.pdf"))
        file("pdf-preview-5.tmp")
        assertFalse(planner.stillEligible(proposed, NOW, idle))
        assertTrue(Files.exists(original))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val IDS = "1593c7e8-8222-4ab2-8cf4-0636ed5b36fd/658ea283-b38f-4aec-8643-5d68532b1804"
        fun times(path: Path, accessed: Long, modified: Long) {
            Files.getFileAttributeView(path, BasicFileAttributeView::class.java)
                .setTimes(FileTime.fromMillis(modified), FileTime.fromMillis(accessed), null)
        }
    }
}
