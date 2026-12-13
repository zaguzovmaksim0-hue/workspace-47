package dev.junta.firmamobile.storagehygiene

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.FileTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheBoundaryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root by lazy { temporary.newFolder("cache").toPath() }
    private val idle = CacheOwnership { CacheUse.Idle(0) }
    private fun planner(cache: Path = root) = StorageHygiene(cache, CacheBudget(50, 0))

    @Test
    fun symbolicLinksCannotSupplyTheRootAnAncestorASubtreeOrAnEntry() {
        val container = temporary.newFolder("elsewhere").toPath()
        val external = Files.createDirectory(container.resolve("cache"))
        val saved = write(external.resolve("document-123.part"), 8)
        val link = Files.createSymbolicLink(root.resolve("alias"), container)
        val linkedCache = Files.createSymbolicLink(root.resolve("cache"), external)
        val folder = Files.createSymbolicLink(root.resolve("browser-documents"), external)
        val payload = Files.createSymbolicLink(root.resolve("pdf-preview-2.tmp"), saved)
        val marker = Files.createSymbolicLink(root.resolve("pdf-preview-3.tmp.lock"), root.resolve("missing"))
        try {
            write(root.resolve("pdf-preview-3.tmp"), 7)
            val plan = planner().plan(NOW) { error("Untrusted or locked payload reached owner") } as CachePlan
            assertTrue(plan.candidates.isEmpty())
            assertEquals(7L, plan.bytesBefore)
            assertSame(CacheReview.Unavailable, planner(linkedCache).plan(NOW, idle))
            assertSame(CacheReview.Unavailable, planner(link.resolve("cache")).plan(NOW, idle))
            assertSame(CacheReview.Unavailable, planner(root.resolve("../cache")).plan(NOW, idle))
            assertSame(CacheReview.Unavailable, planner(root.fileName).plan(NOW, idle))
            assertTrue(Files.isSymbolicLink(payload))
            assertEquals(8L, Files.size(saved))
        } finally {
            listOf(link, linkedCache, folder, payload, marker).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun rejectARealFilesDirectoryEvenWhenNamesAndIdleSignalsMatch() {
        val filesDir = temporary.newFolder("files").toPath()
        write(filesDir.resolve("expediente-7.part"), 2)
        assertSame(CacheReview.Unavailable, planner(filesDir).plan(NOW, idle))
    }

    @Test
    fun knownAliasOfSavedReceiptIsNotAnEvictionEvenWhenItLooksTemporary() {
        val saved = write(root.resolve("justificante.pdf"), 4)
        val documents = Files.createDirectory(root.resolve("browser-documents"))
        Files.createLink(documents.resolve("document-2.part"), saved)
        val plan = planner().plan(NOW) { error("Alias should be excluded") } as CachePlan
        assertTrue(plan.candidates.isEmpty())
        assertEquals(4L, Files.size(saved))
    }

    @Test
    fun rootAndFileReplacementsAndFreshReadsInvalidateOldSuggestions() {
        val temp = write(root.resolve("pdf-preview-19.tmp"), 5)
        val scan = planner()
        val old = (scan.plan(NOW, idle) as CachePlan).candidates.single()
        Files.setLastModifiedTime(temp, FileTime.fromMillis(NOW - 1))
        assertFalse(scan.stillEligible(old, NOW, idle))
        val updated = (scan.plan(NOW, idle) as CachePlan).candidates.single()
        val detached = Files.move(root, root.resolveSibling("old-cache"))
        Files.createDirectory(root)
        Files.move(detached.resolve(temp.fileName), temp)
        assertFalse(scan.stillEligible(updated, NOW, idle))
        Files.delete(temp)
        Files.createSymbolicLink(temp, detached.resolve("gone"))
        try {
            assertFalse(scan.stillEligible(updated, NOW, idle))
        } finally {
            Files.delete(temp)
        }
    }

    @Test
    fun limitIncludesUnmanagedEntriesAndAppliesBeforeAnyPartialProposal() {
        write(root.resolve("expediente-4.part"), 3)
        repeat(4_095) { Files.createFile(root.resolve("unrelated-$it")) }
        assertEquals(1, (planner().plan(NOW, idle) as CachePlan).candidates.size)
        Files.createFile(root.resolve("one-more"))
        assertSame(CacheReview.Unavailable, planner().plan(NOW) { error("Limit exceeded") })
    }

    @Test
    fun timeAndQuotaExtremesAreSafeAndZeroByteFilesCannotRelievePressure() {
        write(root.resolve("pdf-preview-1.tmp"), 0)
        write(root.resolve("pdf-preview-2.tmp"), 2)
        val scan = StorageHygiene(root, CacheBudget(Long.MAX_VALUE, 0))
        val pressure = scan.plan(NOW, idle) as CachePlan
        assertEquals("pdf-preview-2.tmp", pressure.candidates.single().relativePath)
        assertThrows(UnsupportedOperationException::class.java) {
            (pressure.candidates as MutableList).clear()
        }
        val retained = scan.plan(Long.MAX_VALUE) { CacheUse.Idle(Long.MIN_VALUE) } as CachePlan
        assertTrue(retained.candidates.isEmpty())
        val expired = scan.plan(Long.MAX_VALUE, idle) as CachePlan
        assertEquals(2, expired.candidates.size)
        assertTrue(expired.candidates.all { it.reason == ReclaimReason.EXPIRED })
    }

    @Test
    fun seededExpiryAndQuotaAlwaysTakeOnlyTheMinimumOldestEligiblePrefix() {
        val random = Random(504023)
        val sizes = (0 until 35).associate { "pdf-preview-$it.tmp" to random.nextInt(0, 100) }
        sizes.forEach { (name, size) -> write(root.resolve(name), size) }
        val total = sizes.values.sum().toLong()
        repeat(300) {
            val ttl = random.nextLong(1, 100)
            val budget = random.nextLong(0, total + 1)
            val ages = sizes.keys.associateWith { random.nextLong(0, 100) }
            val active = ages.keys.filter { random.nextBoolean() }.toSet()
            val ownership = CacheOwnership { name ->
                if (name in active) CacheUse.Active else CacheUse.Idle(NOW - ages.getValue(name))
            }
            val scanner = StorageHygiene(root, CacheBudget(ttl, budget))
            val plan = scanner.plan(NOW, ownership) as CachePlan
            val oldest = ages.keys.minus(active).sortedWith(compareBy({ -ages.getValue(it) }, { it }))
            val expired = oldest.filter { ages.getValue(it) >= ttl }
            val lru = oldest.minus(expired.toSet()).filter { sizes.getValue(it) > 0 }
            val afterExpiry = total - expired.sumOf { sizes.getValue(it) }
            val estimates = lru.runningFold(afterExpiry) { bytes, name -> bytes - sizes.getValue(name) }
            val evictions = estimates.indexOfFirst { it <= budget }.let { if (it < 0) lru.size else it }
            assertEquals(expired + lru.take(evictions), plan.candidates.map { it.relativePath })
            assertEquals(total, plan.bytesBefore)
            assertEquals(estimates[evictions], plan.bytesAfter)
            assertEquals(maxOf(0, plan.bytesAfter - budget), plan.overBudgetBytes)
            assertEquals(total - plan.bytesAfter, plan.candidates.sumOf { it.bytes })
        }
    }

    private fun write(path: Path, size: Int): Path {
        Files.write(path, ByteArray(size))
        val instant = FileTime.fromMillis(0)
        Files.getFileAttributeView(path, BasicFileAttributeView::class.java).setTimes(instant, instant, null)
        return path
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
