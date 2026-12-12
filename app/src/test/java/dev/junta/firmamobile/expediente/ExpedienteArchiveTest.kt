package dev.junta.firmamobile.expediente

import java.io.InputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExpedienteArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val clock = Clock.fixed(Instant.parse("2026-07-10T20:05:01Z"), ZoneOffset.ofHours(2))
    private val archive get() = ExpedienteArchive(folder.root, clock)

    @Test fun exactSelectedBytesAppearOnceEachWithTheirOwnHashesAndDates() {
        val document = ByteArray(43_047) { (it * 53).toByte() }
        val receipt = "%PDF-1.7\nSynthetic content not for the manifest".toByteArray()
        val metadata = ExpedienteMetadata(
            origin = ExpedienteMetadata.Origin.DOCUMENT,
            date = Instant.parse("2026-06-14T08:03:00Z"),
            caseNumber = "XY/2026-100",
            csv = "AB12-CD34",
            signature = ExpedienteMetadata.Signature.PRESENT,
        )
        val selected = listOf(
            ExpedienteDocument(ExpedienteDocument.Kind.DOCUMENT, "private.PDF", document.size.toLong()) {
                document.inputStream()
            },
            ExpedienteDocument(ExpedienteDocument.Kind.RECEIPT, "private.PDF", metadata = metadata) {
                receipt.inputStream()
            },
        )
        val entries = archive.withVerifiedArchive(selected) { stream, bytes ->
            val zip = stream.readBytes()
            assertEquals(bytes, zip.size.toLong())
            unpack(zip.inputStream())
        }

        assertEquals(listOf("documento-001.pdf", "justificante-002.pdf", "manifiesto.txt"), entries.keys.toList())
        assertArrayEquals(document, entries.getValue("documento-001.pdf"))
        assertArrayEquals(receipt, entries.getValue("justificante-002.pdf"))
        val manifest = entries.getValue("manifiesto.txt").decodeToString()
        assertTrue(manifest.contains("Creación local (UTC): 2026-07-10T20:05:01Z"))
        assertFalse(manifest.contains("private"))
        assertFalse(manifest.contains("Synthetic content"))
        assertTrue(manifest.contains("no acredita"))
        val first = manifest.substringAfter("documento-001.pdf").substringBefore("justificante-002.pdf")
        val second = manifest.substringAfter("justificante-002.pdf")
        assertTrue(first.contains("Bytes: " + document.size))
        assertTrue(first.contains("SHA-256: " + sha256(entries.getValue("documento-001.pdf"))))
        assertTrue(first.contains("Fecha de origen (UTC): desconocida"))
        assertTrue(first.contains("Firma: sin datos"))
        assertFalse(first.contains("AB12-CD34"))
        assertTrue(second.contains("SHA-256: " + sha256(entries.getValue("justificante-002.pdf"))))
        assertTrue(second.contains("Fecha de origen (UTC): 2026-06-14T08:03:00Z"))
        assertTrue(second.contains("Origen de los datos: documento"))
        assertTrue(second.contains("Expediente: XY/2026-100"))
        assertTrue(second.contains("CSV: AB12-CD34"))
        assertTrue(second.contains("Firma: presencia indicada"))
        assertFalse(metadata.toString().contains("AB12-CD34"))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun unpack(source: InputStream): Map<String, ByteArray> = ZipInputStream(source).use { zip ->
        val content = linkedMapOf<String, ByteArray>()
        while (true) {
            val entry = zip.nextEntry ?: break
            assertFalse(entry.isDirectory)
            assertFalse(content.containsKey(entry.name))
            content[entry.name] = zip.readBytes()
            zip.closeEntry()
        }
        content
    }
}
