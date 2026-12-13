package dev.junta.firmamobile.backupguard

import dev.junta.firmamobile.backupguard.BackupCheck.Rejected
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.SecretKey

/** Inclusive minima from trusted state outside this archive, never from its own manifest. */
internal data class BackupFloor(val minimumSchema: Int, val minimumGeneration: Long) {
    init {
        require(minimumSchema > 0 && minimumGeneration > 0)
    }
}

internal sealed interface BackupCheck {
    data class Verified(val schema: Int, val generation: Long, val files: Int, val payloadBytes: Long) : BackupCheck

    // No file names, digests, exception text or partially authenticated metadata escape on failure.
    enum class Rejected : BackupCheck {
        AUTHENTICATION,
        KEY_UNAVAILABLE,
        DOWNGRADE,
        UNSUPPORTED_SCHEMA,
        MALFORMED,
        LIMIT,
        CONTENT,
        INCOMPLETE,
        READ_FAILED,
    }
}

/**
 * Consumes and closes a finite local backup, without extracting files. Call off the UI thread.
 * Use a dedicated, randomly generated RAW HmacSHA256 key (at least 32 bytes) per backup lineage,
 * not a user password. Keys whose size cannot be established are rejected.
 * This checks integrity, not confidentiality: store only data suitable for that storage medium.
 *
 * The result applies to the bytes consumed, not a URI that might later change. An authentic old
 * snapshot is indistinguishable from a current one without an independent generation floor.
 * Use strictly increasing generations and persist the next minimum separately to reject repeats.
 */
internal fun verifyBackup(archive: InputStream, key: SecretKey, floor: BackupFloor): BackupCheck = try {
    archive.use {
        val zip = StoredBackupZip(it)
        val manifest = authenticatedManifest(zip.readManifest(), key, floor)
        for (entry in manifest.entries) zip.checkPayload(entry)
        zip.verifyDirectoryAndEnd()
        BackupCheck.Verified(manifest.schema, manifest.generation, manifest.entries.size, manifest.bytes)
    }
} catch (failure: BackupRejection) {
    failure.reason
} catch (_: EOFException) {
    Rejected.INCOMPLETE
} catch (_: IOException) {
    Rejected.READ_FAILED
} catch (_: SecurityException) {
    Rejected.READ_FAILED
} catch (_: GeneralSecurityException) {
    Rejected.KEY_UNAVAILABLE
} catch (_: ProviderException) {
    Rejected.KEY_UNAVAILABLE
}

internal class BackupRejection(val reason: Rejected) : Exception()

internal fun checkBackupField(condition: Boolean, reason: Rejected = Rejected.MALFORMED) {
    if (!condition) throw BackupRejection(reason)
}
