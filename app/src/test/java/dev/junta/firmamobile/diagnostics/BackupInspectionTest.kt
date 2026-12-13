package dev.junta.firmamobile.diagnostics

import dev.junta.firmamobile.backupguard.BackupCheck
import dev.junta.firmamobile.backupguard.BackupFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupInspectionTest {
    @Test
    fun exactKeyAndTrustedFloorAreRequiredBeforeAFileIsReported() {
        val data = BackupFixture()
        val zip = data.zip()
        val key = data.key.encoded
        for (floor in 1L..35L) {
            val report = inspectBackup(floor, key.inputStream()) { zip.inputStream() }
            assertEquals(floor <= 32, report is BackupCheck.Verified)
        }
        key[0] = key[0].inc()
        assertTrue(inspectBackup(1, key.inputStream()) { zip.inputStream() } is BackupCheck.Rejected)
    }

    @Test
    fun neverConsumeArchiveWithAnEmptyShortOrOversizedKey() {
        for (size in listOf(0, 1, 31, 33, 65, 4096)) {
            val result = inspectBackup(1, ByteArray(size).inputStream()) { error("Should not read the archive") }
            assertEquals(BackupCheck.Rejected.KEY_UNAVAILABLE, result)
        }
    }
}
