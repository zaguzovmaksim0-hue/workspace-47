package dev.junta.firmamobile.docfiling

import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilingBatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val date = LocalDate.of(2026, 12, 12)
    private val receipt = filing("Padrón")

    @Test
    fun caseEquivalentExistingAndReservedPathsSkipOnlyOccupiedNumbersInTheirOwnFolder() {
        val stem = "Familia/2026/DGT/2026-12-12_DGT_NIF-oculto_Padron"
        val existing = mutableListOf(stem.uppercase(Locale.ROOT) + ".PDF", stem + "_v3.pdf")
        val batch = FilingBatch(existing)
        existing.clear()
        assertEquals(stem + "_v2.pdf", batch.reserve(receipt)?.relativePath)
        assertEquals(stem + "_v4.pdf", batch.reserve(filing("Padro\u0301n"))?.relativePath)
        assertEquals(stem + "_v5.pdf", batch.reserve(receipt)?.relativePath)
        assertEquals(1, batch.reserve(filing("Padrón", profile = "Trabajo"))?.version)
        assertEquals(1, batch.reserve(filing("Padrón", authority = "INSS"))?.version)
        assertEquals(1, batch.reserve(filing("Padrón", format = ArchiveFormat.CSIG))?.version)
        assertEquals(1, batch.reserve(filing("Padrón", year = 2025))?.version)
    }

    @Test
    fun atomicWriterRetriesARealCollisionWithoutReplacingTheExistingContent() {
        val root = folder.newFolder().toPath()
        val directory = Files.createDirectories(root.resolve(receipt.preview().directory))
        val original = directory.resolve(receipt.preview().fileName)
        val firstBytes = byteArrayOf(1, 2, 3)
        val secondBytes = byteArrayOf(4, 5)
        Files.write(original, firstBytes, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS)

        // Only this test owns the pre-created tree. Production providers own their directory handles.
        val placed = requireNotNull(receipt.createNew { path ->
            try {
                Files.write(
                    directory.resolve(path.fileName),
                    secondBytes,
                    StandardOpenOption.CREATE_NEW,
                    LinkOption.NOFOLLOW_LINKS,
                )
                EntryCreation.CREATED
            } catch (_: FileAlreadyExistsException) {
                EntryCreation.OCCUPIED
            }
        })

        assertEquals(2, placed.version)
        assertTrue(placed.fileName.endsWith("_v2.pdf"))
        assertArrayEquals(firstBytes, Files.readAllBytes(original))
        assertArrayEquals(secondBytes, Files.readAllBytes(root.resolve(placed.relativePath)))
    }

    @Test
    fun refusalOrAmbiguousFailureIsNotACollisionAndNeverTriggersAnotherWrite() {
        var calls = 0
        assertNull(receipt.createNew { calls++; EntryCreation.REFUSED })
        assertNull(receipt.createNew { calls++; throw IOException(it.relativePath) })
        assertNull(receipt.createNew { calls++; throw SecurityException(it.relativePath) })
        assertEquals(3, calls)
    }

    @Test
    fun duplicateAndSnapshotLimitsAreFailClosedEvenForUnboundedInput() {
        var calls = 0
        assertNull(receipt.createNew { calls++; EntryCreation.OCCUPIED })
        assertEquals(999, calls)
        assertThrows(IllegalArgumentException::class.java) {
            FilingBatch(generateSequence { "same" }.asIterable())
        }
        assertThrows(IllegalArgumentException::class.java) { FilingBatch(listOf("x".repeat(513))) }
        val full = FilingBatch(List(4096) { "occupied-$it" })
        assertNull(full.reserve(receipt))
    }

    @Test
    fun parallelBatchPlanningCannotHandOutTheSamePathTwice() {
        val batch = FilingBatch()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val requests = List(80) { Callable { requireNotNull(batch.reserve(receipt)) } }
            val plans = pool.invokeAll(requests, 10, TimeUnit.SECONDS).map { it.get() }
            assertEquals(80, plans.map { it.relativePath }.distinct().size)
            assertEquals((1..80).toList(), plans.map { it.version }.sorted())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun versionBudgetNeverCutsTheExtensionOrWrapsBackToOne() {
        val plan = filing("転".repeat(200), authority = "A".repeat(48), format = ArchiveFormat.XSIG)
        val batch = FilingBatch()
        repeat(998) { assertEquals(it + 1, batch.reserve(plan)?.version) }
        val last = requireNotNull(batch.reserve(plan))
        assertTrue(last.fileName.endsWith("_v999.xsig"))
        assertEquals(177, last.fileName.toByteArray().size)
        assertNull(batch.reserve(plan))
        assertNull(batch.reserve(plan))
    }

    @Test
    fun sparsePreexistingVersionsAreFilledDeterministicallyRegardlessOfInputOrder() {
        val random = Random(43)
        val prefix = receipt.preview().relativePath.removeSuffix(".pdf")
        repeat(100) {
            val occupied = (1..40).filter { random.nextBoolean() }.toSet()
            val names = occupied.map { if (it == 1) "$prefix.pdf" else "${prefix}_v$it.pdf" }
            val batch = FilingBatch(names.shuffled(random))
            val expected = (1..60).filterNot(occupied::contains).take(20)
            assertEquals(expected, List(20) { batch.reserve(receipt)?.version })
        }
    }

    @Test
    fun generatedUnicodeLabelsPreserveTheSuffixWithinTheByteBudget() {
        val random = Random(20261213)
        val parts = listOf("á", "u\u0308", "Ñ", "文", "Ж", " ", "—", "№", "_", "2026", "ß", "A", "·")
        repeat(360) {
            val format = ArchiveFormat.entries.random(random)
            val title = "Alta " + List(random.nextInt(1, 100)) { parts.random(random) }.joinToString("")
            val plan = filing(title, authority = "A".repeat(48), format = format)
            val index = FilingBatch()
            val seen = mutableSetOf<String>()
            for (version in 1..random.nextInt(2, 9)) {
                val destination = requireNotNull(index.reserve(plan))
                val suffix = if (version == 1) "" else "_v$version"
                assertEquals(version, destination.version)
                assertTrue(seen.add(destination.relativePath))
                assertTrue(destination.fileName.endsWith(suffix + "." + format.name.lowercase(Locale.ROOT)))
                assertTrue(destination.fileName.toByteArray().size <= 180)
                assertEquals(4, destination.relativePath.split('/').size)
                assertFalse(destination.relativePath.contains('\uFFFD'))
                assertEquals(destination.relativePath, destination.relativePath.toByteArray().decodeToString())
            }
        }
    }

    private fun filing(
        title: String,
        authority: String = "DGT",
        profile: String = "Familia",
        format: ArchiveFormat = ArchiveFormat.PDF,
        year: Int = date.year,
    ) = DocumentFiling(profile, date.withYear(year), authority, title, format)
}
