package dev.junta.firmamobile.backupguard

import dev.junta.firmamobile.backupguard.BackupCheck.Rejected
import java.io.DataInputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

internal const val MANIFEST_ID = "manifest.dat"
internal const val MANIFEST_LIMIT = 96 * 1024
private const val SCHEMA = 1
private const val HMAC = "HmacSHA256"
private const val MIN_HMAC_KEY_BYTES = 32
private const val HASH_BYTES = 32
private const val MAX_FILES = 512
internal const val MAX_FILE_BYTES = 32 * 1024 * 1024
private const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
private const val MAX_ID_BYTES = 128

internal class BackupItem(val id: String, val length: Int, val digest: ByteArray)

internal class BackupManifest(val schema: Int, val generation: Long, val entries: List<BackupItem>, val bytes: Long)

/**
 * First ZIP member: body followed by the full HMAC-SHA-256 of UTF-8 "FirmaMobile:backupguard",
 * a zero byte, and body. Body is big-endian: positive i32 schema, positive i64 generation, u16
 * count, then (u16 ID byte count, ASCII ID, nonnegative i32 payload size, raw 32-byte SHA-256)
 * in exactly the order of the payload members. IDs are flat logical IDs, not original file names.
 */
internal fun authenticatedManifest(bytes: ByteArray, key: SecretKey, floor: BackupFloor): BackupManifest = try {
    checkBackupField(bytes.size > HASH_BYTES)
    val length = bytes.size - HASH_BYTES
    val mac = Mac.getInstance(HMAC)
    mac.init(checkedHmacKey(key))
    mac.update("FirmaMobile:backupguard\u0000".toByteArray(Charsets.UTF_8))
    mac.update(bytes, 0, length)
    val tag = bytes.copyOfRange(length, bytes.size)
    checkBackupField(MessageDigest.isEqual(mac.doFinal(), tag), Rejected.AUTHENTICATION)
    DataInputStream(bytes.inputStream(0, length)).use { it.readBody(floor) }
} finally {
    bytes.fill(0)
}

private fun checkedHmacKey(key: SecretKey): SecretKeySpec {
    checkBackupField(key.algorithm.equals(HMAC, ignoreCase = true), Rejected.KEY_UNAVAILABLE)
    checkBackupField(key.format.equals("RAW", ignoreCase = true), Rejected.KEY_UNAVAILABLE)
    val material = key.encoded ?: throw BackupRejection(Rejected.KEY_UNAVAILABLE)
    checkBackupField(material.size >= MIN_HMAC_KEY_BYTES, Rejected.KEY_UNAVAILABLE)
    // Initialize from the exact bytes checked, without a second read or mutating caller-owned material.
    return SecretKeySpec(material, HMAC)
}

private fun DataInputStream.readBody(floor: BackupFloor): BackupManifest {
    val schema = readInt()
    checkBackupField(schema > 0)
    checkBackupField(schema >= floor.minimumSchema, Rejected.DOWNGRADE)
    checkBackupField(schema == SCHEMA, Rejected.UNSUPPORTED_SCHEMA)
    val generation = readLong()
    checkBackupField(generation > 0)
    checkBackupField(generation >= floor.minimumGeneration, Rejected.DOWNGRADE)
    val count = readUnsignedShort()
    checkBackupField(count > 0)
    checkBackupField(count <= MAX_FILES, Rejected.LIMIT)
    val ids = mutableSetOf<String>()
    var total = 0L
    val entries = List(count) {
        val id = readId()
        checkBackupField(ids.add(id))
        val length = readInt()
        checkBackupField(length >= 0)
        total += length
        checkBackupField(length <= MAX_FILE_BYTES && total <= MAX_TOTAL_BYTES, Rejected.LIMIT)
        BackupItem(id, length, ByteArray(HASH_BYTES).also(::readFully))
    }
    checkBackupField(read() == -1)
    return BackupManifest(schema, generation, entries, total)
}

private fun DataInputStream.readId(): String {
    val size = readUnsignedShort()
    checkBackupField(size in 1..MAX_ID_BYTES)
    val id = ByteArray(size).also(::readFully).toString(Charsets.US_ASCII)
    checkBackupField(id != MANIFEST_ID && !id.endsWith('.') && ".." !in id)
    checkBackupField(id.first().isIdCharacter() && id.all { it.isIdCharacter() || it in "-_." })
    return id
}

private fun Char.isIdCharacter(): Boolean = this in 'a'..'z' || this in '0'..'9'
