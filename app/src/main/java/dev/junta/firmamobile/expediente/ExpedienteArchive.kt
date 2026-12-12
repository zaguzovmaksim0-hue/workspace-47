package dev.junta.firmamobile.expediente

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Blocking, local-only operation for a worker thread. Use an app-private cache, not shared storage.
 * A ZIP is not encryption. The packer owns every opened stream and only its own temporary file.
 * It never writes a user destination, submits a case, or marks a SAF export successful.
 */
internal class ExpedienteArchive(private val privateCache: File, private val clock: Clock = Clock.systemUTC()) {
    /**
     * [useVerified] borrows a read-only stream and its byte count, only after successful close and
     * read-back. The stream expires on return. Any subsequent destination/commit is the caller's.
     * Cancellation is cooperative between reads; the caller must bound any blocking source operation.
     */
    fun <T> withVerifiedArchive(
        selected: List<ExpedienteDocument>,
        isCancelled: () -> Boolean = { false },
        useVerified: (InputStream, Long) -> T,
    ): T {
        val count = selected.size
        require(count in 1..MAX_FILES)
        val documents = List(count) { selected[it] }
        require(documents.all { it.expectedBytes == null || it.expectedBytes in 1..MAX_FILE_BYTES })
        // Each source must be non-empty. Reserve the known lengths and one byte per unknown
        // before opening any document; spend only the unreserved bytes on unknown lengths.
        val reserved = documents.sumOf { it.expectedBytes ?: 1L }
        require(reserved <= MAX_TOTAL_BYTES)

        val work = ArchiveWork(isCancelled, MAX_TOTAL_BYTES - reserved)
        work.checkActive()
        val cache = privateCache.toPath()
        ensureArchive(Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS))
        val stage = Files.createTempFile(cache, "expediente-", ".part")
        return try {
            val output = Files.newOutputStream(stage, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
            val (records, length) = output.use {
                val bounded = BoundedOutput(it)
                work.pack(documents, clock.instant(), bounded) to bounded.written
            }
            work.checkActive()
            ensureArchive(length == Files.size(stage))
            ZipFile(stage.toFile()).use { work.verify(it, records) }
            Files.newInputStream(stage, LinkOption.NOFOLLOW_LINKS).use {
                work.checkActive()
                useVerified(it, length)
            }
        } finally {
            Files.deleteIfExists(stage)
        }
    }

    companion object {
        const val MAX_FILES = 32
        const val MAX_FILE_BYTES = 32L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    }
}

private const val MAX_ARCHIVE_BYTES = ExpedienteArchive.MAX_TOTAL_BYTES + 1024 * 1024
private const val MAX_MANIFEST_BYTES = 64L * 1024
private const val MAX_READ_CALLS = 262_144
private const val MANIFEST_NAME = "manifiesto.txt"
private class Record(val name: String, val bytes: Long, val sha256: String)

private class ArchiveWork(private val cancelled: () -> Boolean, private var spareBytes: Long) {
    private var readsLeft = MAX_READ_CALLS

    fun checkActive() {
        if (Thread.currentThread().isInterrupted || cancelled()) throw CancellationException()
    }

    fun pack(documents: List<ExpedienteDocument>, created: Instant, target: OutputStream): List<Record> {
        val entries = mutableListOf<Record>()
        ZipOutputStream(target.buffered()).use { zip ->
            // Already-compressed documents: single-pass streaming without expensive recompression.
            zip.setLevel(Deflater.NO_COMPRESSION)
            documents.forEachIndexed { index, document ->
                checkActive()
                val name = document.archiveName(index + 1)
                val limit = document.expectedBytes ?: minOf(spareBytes + 1, ExpedienteArchive.MAX_FILE_BYTES)
                zip.putNextEntry(ZipEntry(name).apply { time = created.toEpochMilli() })
                val record = copyDocument(document, name, limit, zip)
                ensureArchive(document.expectedBytes == null || document.expectedBytes == record.bytes)
                zip.closeEntry()
                entries.add(record)
                if (document.expectedBytes == null) spareBytes -= record.bytes - 1
            }
            checkActive()
            val manifest = manifest(documents, entries, created)
            zip.putNextEntry(ZipEntry(MANIFEST_NAME).apply { time = created.toEpochMilli() })
            entries.add(transfer(MANIFEST_NAME, manifest.inputStream(), MAX_MANIFEST_BYTES, zip))
            zip.closeEntry()
        }
        return entries
    }

    private fun copyDocument(
        document: ExpedienteDocument,
        name: String,
        limit: Long,
        zip: ZipOutputStream,
    ): Record = try {
        document.open().use { transfer(name, it, limit, zip) }
    } catch (_: IOException) {
        // Providers can put content URIs and identifiers in exception text.
        checkActive()
        throw IOException("Cannot package selected document")
    } catch (_: SecurityException) {
        throw IOException("Cannot access selected document")
    }

    fun verify(zip: ZipFile, records: List<Record>) {
        ensureArchive(zip.size() == records.size)
        for (record in records) {
            checkActive()
            val entry = zip.getEntry(record.name) ?: throw IOException("Missing ZIP entry")
            ensureArchive(entry.size == record.bytes)
            val actual = zip.getInputStream(entry).use { transfer(record.name, it, record.bytes, null) }
            ensureArchive(actual.bytes == record.bytes && actual.sha256 == record.sha256)
        }
    }

    private fun transfer(name: String, input: InputStream, limit: Long, output: OutputStream?): Record {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val hash = MessageDigest.getInstance("SHA-256")
        var size = 0L
        while (true) {
            checkActive()
            ensureArchive(--readsLeft >= 0)
            // At the boundary read only a single extra byte to distinguish exact EOF from overflow.
            val request = minOf(buffer.size.toLong(), limit - size + 1).toInt()
            val read = input.read(buffer, 0, request)
            checkActive()
            if (read == -1) break
            ensureArchive(read in 1..request && size + read <= limit)
            output?.write(buffer, 0, read)
            hash.update(buffer, 0, read)
            size += read
        }
        ensureArchive(size > 0)
        return Record(name, size, hash.digest().toHexString())
    }
}

/** Non-owning sink: limit the complete ZIP including central directory, data descriptors and headers. */
private class BoundedOutput(private val target: OutputStream) : OutputStream() {
    var written = 0L
        private set

    override fun write(value: Int) {
        ensureArchive(written < MAX_ARCHIVE_BYTES)
        target.write(value)
        written++
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        ensureArchive(length in 0..MAX_ARCHIVE_BYTES - written)
        target.write(bytes, offset, length)
        written += length
    }
}

private fun ensureArchive(condition: Boolean) {
    if (!condition) throw IOException("Incomplete or oversized expediente")
}

private fun manifest(documents: List<ExpedienteDocument>, records: List<Record>, created: Instant): ByteArray =
    buildString {
        appendLine("Expediente local")
        appendLine("Creación local (UTC): $created")
        appendLine("Las fechas del ZIP corresponden al empaquetado, no a la presentación.")
        appendLine("Este índice no acredita presentación, aceptación ni validez de firmas o códigos.")
        appendLine("Los datos de origen se reproducen sin verificar. El ZIP no está cifrado.")
        records.forEachIndexed { index, record ->
            val metadata = documents[index].metadata
            appendLine()
            appendLine(record.name)
            appendLine("Bytes: ${record.bytes}")
            appendLine("SHA-256: ${record.sha256}")
            appendLine("Origen de los datos: ${metadata?.origin?.description ?: "sin datos"}")
            appendLine("Fecha de origen (UTC): ${metadata?.date ?: "desconocida"}")
            metadata?.caseNumber?.let { appendLine("Expediente: $it") }
            metadata?.csv?.let { appendLine("CSV: $it") }
            appendLine("Firma: ${metadata?.signature?.description ?: "sin datos"}")
        }
    }.encodeToByteArray()
