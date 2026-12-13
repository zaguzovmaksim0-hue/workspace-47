package dev.junta.firmamobile.diagnostics

import dev.junta.firmamobile.backupguard.BackupCheck
import dev.junta.firmamobile.backupguard.BackupFloor
import dev.junta.firmamobile.backupguard.verifyBackup
import java.io.InputStream
import javax.crypto.spec.SecretKeySpec

private const val RAW_KEY_BYTES = 32

/** The interactive format accepts a separate 256-bit binary file, never a PIN or a password. */
internal fun inspectBackup(minimum: Long, material: InputStream, archive: () -> InputStream): BackupCheck {
    val buffer = ByteArray(RAW_KEY_BYTES)
    return try {
        val exact = material.use { it.readExactKey(buffer) }
        if (!exact || minimum < 1) BackupCheck.Rejected.KEY_UNAVAILABLE else {
            val key = SecretKeySpec(buffer, "HmacSHA256")
            verifyBackup(archive(), key, BackupFloor(minimumSchema = 1, minimumGeneration = minimum))
        }
    } finally {
        buffer.fill(0)
    }
}

private fun InputStream.readExactKey(buffer: ByteArray): Boolean {
    var offset = 0
    while (offset < buffer.size) {
        val count = read(buffer, offset, buffer.size - offset)
        if (count <= 0) return false
        offset += count
    }
    return read() == -1
}
