package dev.junta.firmamobile.backupguard

import dev.junta.firmamobile.backupguard.BackupCheck.Rejected
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32

private const val LOCAL = 0x04034b50
private const val CENTRAL = 0x02014b50
private const val END = 0x06054b50
private const val LOCAL_BYTES = 30
private const val CENTRAL_BYTES = 46
private const val END_BYTES = 22
private const val STORED_VERSION = 10
private const val UTF8_FLAG = 0x0800
private const val FIXED_TIME = 0x28210000
private const val CHUNK = 8192

/**
 * Canonical v1 ZIP profile (PKWARE APPNOTE §§4.3.7, 4.3.12, 4.3.16). Single disk, STORED,
 * DOS version 1.0, EFS only, DOS timestamp 2000-01-01 00:00, no attributes, extras, directories,
 * comments, descriptors or ZIP64. No decompression or seeking. ZipInputStream alone accepts
 * missing central directories; bind each central record to the corresponding physical header.
 */
internal class StoredBackupZip(private val source: InputStream) {
    private val records = mutableListOf<LocalRecord>()
    private var position = 0
    private val buffer = ByteArray(CHUNK)

    fun readManifest(): ByteArray {
        val header = nextRecord(MANIFEST_ID, MANIFEST_LIMIT)
        val bytes = bytes(header.length)
        val crc = CRC32().apply { update(bytes) }
        checkBackupField(crc.value.toInt() == header.crc, Rejected.CONTENT)
        return bytes
    }

    fun checkPayload(item: BackupItem) {
        val header = nextRecord(item.id, MAX_FILE_BYTES)
        checkBackupField(header.length == item.length, Rejected.CONTENT)
        val digest = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var left = item.length
        try {
            while (left > 0) {
                val count = minOf(left, buffer.size)
                fill(buffer, count)
                digest.update(buffer, 0, count)
                crc.update(buffer, 0, count)
                left -= count
            }
            checkBackupField(MessageDigest.isEqual(digest.digest(), item.digest), Rejected.CONTENT)
            checkBackupField(crc.value.toInt() == header.crc, Rejected.CONTENT)
        } finally {
            buffer.fill(0)
        }
    }

    fun verifyDirectoryAndEnd() {
        val start = position
        for (record in records) checkCentral(record)
        val size = position - start
        val end = bytes(END_BYTES).littleEndian()
        checkBackupField(end.int == END && end.int == 0)
        checkBackupField(end.short.toInt() == records.size && end.short.toInt() == records.size)
        checkBackupField(end.int == size && end.int == start)
        checkBackupField(end.short.toInt() == 0 && source.read() == -1)
    }

    private fun nextRecord(id: String, limit: Int): LocalRecord {
        val offset = position
        val local = bytes(LOCAL_BYTES)
        val header = local.littleEndian()
        checkBackupField(header.int == LOCAL && header.short.toInt() == STORED_VERSION)
        checkBackupField(header.short.toInt() == UTF8_FLAG && header.short.toInt() == 0)
        checkBackupField(header.int == FIXED_TIME)
        val crc = header.int
        val length = header.int
        checkBackupField(length in 0..limit, Rejected.LIMIT)
        checkBackupField(header.int == length)
        val name = id.toByteArray(Charsets.US_ASCII)
        checkBackupField(header.short.toInt() == name.size && header.short.toInt() == 0)
        checkBackupField(bytes(name.size).contentEquals(name))
        val record = LocalRecord(offset, local.copyOfRange(Int.SIZE_BYTES, LOCAL_BYTES), name, length, crc)
        records += record
        return record
    }

    private fun checkCentral(record: LocalRecord) {
        val header = bytes(CENTRAL_BYTES).littleEndian()
        checkBackupField(header.int == CENTRAL && header.short.toInt() == STORED_VERSION)
        val fields = ByteArray(record.fields.size)
        header.get(fields)
        checkBackupField(record.fields.contentEquals(fields))
        // No comment, extra disks, internal attributes or external attributes (10 bytes).
        checkBackupField(header.long == 0L && header.short.toInt() == 0)
        checkBackupField(header.int == record.offset)
        checkBackupField(bytes(record.id.size).contentEquals(record.id))
    }

    private fun bytes(count: Int): ByteArray = ByteArray(count).also { fill(it, count) }

    private fun fill(target: ByteArray, count: Int) {
        var at = 0
        while (at < count) {
            val progress = source.read(target, at, count - at)
            if (progress == -1) throw EOFException()
            checkBackupField(progress in 1..(count - at), Rejected.READ_FAILED)
            at += progress
        }
        position += count
    }

    private fun ByteArray.littleEndian(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

    private class LocalRecord(
        val offset: Int,
        val fields: ByteArray,
        val id: ByteArray,
        val length: Int,
        val crc: Int,
    )
}
