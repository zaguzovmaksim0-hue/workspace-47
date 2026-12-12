package dev.junta.firmamobile.expediente

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipFile
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExpedientePropertyTest {
    @get:Rule val cache = TemporaryFolder()
    private val clock = Clock.fixed(Instant.parse("2026-07-02T17:31:22Z"), ZoneOffset.UTC)
    private val archive get() = ExpedienteArchive(cache.root, clock)

    @Test fun seededNamesAndShortReadsPreserveOrderBytesAndDigestWithoutIncludingRawNames() {
        val random = Random(0x51A7E)
        val names = listOf(
            null, "", ".", "..", "PRIVATE/../a.pdf", "PRIVATE\\NUL.PDF", "PRIVATE\nCSV: fake.txt",
            "CON", "AUX.xml", "COM1.p7s", "LPT1", "PRIVATE\u0000.doc", "a\u202Efdp.exe",
            "private.CSIG", "é.pdf", "e\u0301.pdf", "manifiesto.txt", "MANIFIESTO.TXT",
            "a/../../b.txt", "x".repeat(8_000) + ".pdf", "x.pdf.", ".hidden", "x..PiC", "a.pdf\u200F",
        )
        val safeName = Regex("(documento|justificante)-[0-9]{3}\\.(pdf|xml|p7s|csig|txt|bin)")
        repeat(10) {
            val payloads = List(ExpedienteArchive.MAX_FILES) { random.nextBytes(random.nextInt(1, 8200)) }
            val opens = IntArray(payloads.size)
            val selection = payloads.mapIndexed { index, payload ->
                val hint = if (index < names.size) names[index] else names.random(random)
                val kind = ExpedienteDocument.Kind.entries.random(random)
                val chunk = random.nextInt(1, 200)
                ExpedienteDocument(kind, hint, if (random.nextBoolean()) payload.size.toLong() else null) {
                    opens[index]++
                    object : ByteArrayInputStream(payload) {
                        override fun read(buffer: ByteArray, offset: Int, len: Int): Int =
                            super.read(buffer, offset, minOf(len, chunk))
                    }
                }
            }
            val result = cache.newFile()
            archive.withVerifiedArchive(selection) { input, size ->
                assertEquals(size, result.outputStream().use { input.copyTo(it) })
            }
            assertTrue(opens.all { it == 1 })
            ZipFile(result).use { zip ->
                val entries = zip.entries().asSequence().toList()
                assertEquals(payloads.size + 1, entries.size)
                assertEquals(entries.size, entries.map { it.name.lowercase() }.toSet().size)
                assertEquals("manifiesto.txt", entries.last().name)
                val manifest = zip.getInputStream(entries.last()).use { it.readBytes().decodeToString() }
                assertFalse(manifest.contains("PRIVATE", ignoreCase = true))
                assertFalse(manifest.contains("CSV:"))
                val sections = manifest.trimEnd().split("\n\n").drop(1)
                assertEquals(payloads.size, sections.size)
                entries.dropLast(1).forEachIndexed { index, entry ->
                    assertTrue(safeName.matches(entry.name))
                    assertTrue(entry.name.startsWith(selection[index].kind.label + "-" +
                        (index + 1).toString().padStart(3, '0') + "."))
                    val recovered = zip.getInputStream(entry).use { it.readBytes() }
                    assertArrayEquals(payloads[index], recovered)
                    val hash = MessageDigest.getInstance("SHA-256").digest(recovered).toHexString()
                    assertEquals(entry.name, sections[index].lineSequence().first())
                    assertTrue("SHA-256: $hash" in sections[index].lines())
                    assertTrue("Bytes: ${recovered.size}" in sections[index].lines())
                }
            }
        }
    }

    @Test fun repeatedNamesAndSourcePathsNeverChangeOutputForTheSameRoleSuffixContentAndClock() {
        fun packed(name: String): ByteArray {
            val duplicate = ExpedienteDocument(ExpedienteDocument.Kind.DOCUMENT, name) {
                byteArrayOf(1, 2, 3).inputStream()
            }
            return archive.withVerifiedArchive(listOf(duplicate, duplicate)) { input, _ -> input.readBytes() }
        }
        assertArrayEquals(packed("C:\\private\\report.PDF"), packed("/unrelated/folder/CON.pdf"))
    }

    @Test fun selectionIsSnapshottedBeforeCallbacksCanChangeIt() {
        val selection = mutableListOf<ExpedienteDocument>()
        var opened = false
        selection += ExpedienteDocument(ExpedienteDocument.Kind.DOCUMENT) {
            selection.clear()
            byteArrayOf(4).inputStream()
        }
        selection += ExpedienteDocument(ExpedienteDocument.Kind.RECEIPT) {
            opened = true
            byteArrayOf(7).inputStream()
        }
        archive.withVerifiedArchive(selection) { _, _ -> assertTrue(opened) }
    }

    @Test fun invalidOrAmbiguousIdentifiersAreRejectedNotTruncatedOrEchoed() {
        val bad = listOf("", "A\nFirma: ok", "A\rCSV", "A\tB", "A\u0000B", "A\u2028B", "A\u202EB",
            "A B", "X".repeat(97), "Z".repeat(20_000), "=new", " A", "B ", "ñ", "A\\B")
        bad.forEach { value ->
            val error = assertThrows(IllegalArgumentException::class.java) {
                ExpedienteMetadata(ExpedienteMetadata.Origin.USER, caseNumber = value)
            }
            assertThrows(IllegalArgumentException::class.java) {
                ExpedienteMetadata(ExpedienteMetadata.Origin.DOCUMENT, csv = value)
            }
            assertFalse(error.message.orEmpty().contains("Firma:"))
        }
        val max = "X".repeat(96)
        val valid = ExpedienteMetadata(ExpedienteMetadata.Origin.USER, caseNumber = max, csv = max)
        assertEquals(max, valid.csv)
        assertEquals(max, valid.caseNumber)
        assertFalse(valid.toString().contains(max))
    }
}
