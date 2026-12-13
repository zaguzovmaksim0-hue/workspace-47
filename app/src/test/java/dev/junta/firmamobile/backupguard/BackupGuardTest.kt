package dev.junta.firmamobile.backupguard

import dev.junta.firmamobile.backupguard.BackupCheck.Rejected
import dev.junta.firmamobile.backupguard.BackupCheck.Verified
import dev.junta.firmamobile.backupguard.BackupFixture.Item
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.zip.ZipEntry
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupGuardTest {
    private val fixture = BackupFixture()
    private val floor = BackupFloor(1, 32L)

    private fun check(bytes: ByteArray, minimum: BackupFloor = floor) =
        verifyBackup(bytes.inputStream(), fixture.key, minimum)

    @Test
    fun ordinaryArchiveReportsOnlyVerifiedAggregate() {
        assertEquals(Verified(1, 32L, 2, 11L), check(fixture.zip()))
    }

    @Test
    fun differentKeyOrChangedAuthenticatedMetadataCannotPassAsPolicyRejection() {
        val wrong = BackupFixture().key
        assertEquals(Rejected.AUTHENTICATION, verifyBackup(fixture.zip().inputStream(), wrong, floor))
        val body = fixture.manifest(schema = 77).apply { this[lastIndex] = (last() + 1).toByte() }
        assertEquals(Rejected.AUTHENTICATION, check(fixture.zip(body)))
    }

    @Test
    fun refusesAnUnrelatedKeyTypeEvenIfJcaWouldAcceptItsBytes() {
        val wrong = SecretKeySpec(fixture.key.encoded, "AES")
        assertEquals(Rejected.KEY_UNAVAILABLE, verifyBackup(fixture.zip().inputStream(), wrong, floor))
    }

    @Test
    fun authenticTagCannotMakeAShortHmacKeyAcceptable() {
        val random = SecureRandom()
        for (size in listOf(1, 16, 31, 32, 33, 64)) {
            val key = SecretKeySpec(ByteArray(size).also(random::nextBytes), "HmacSHA256")
            val signed = BackupFixture(key).zip()
            val expected = if (size < 32) Rejected.KEY_UNAVAILABLE else Verified(1, 32L, 2, 11L)
            val source = TrackingStream(signed)
            assertEquals("key bytes: $size", expected, verifyBackup(source, key, floor))
            assertEquals(1, source.closes)
        }
    }

    @Test
    fun checkedMaterialIsReadOnlyOnceAndNotOverwritten() {
        val original = fixture.key.encoded
        val readOnce = object : SecretKey by fixture.key {
            var reads = 0
            override fun getEncoded(): ByteArray {
                reads++
                return original
            }
        }
        assertEquals(Verified(1, 32L, 2, 11L), verifyBackup(fixture.zip().inputStream(), readOnce, floor))
        assertEquals(1, readOnce.reads)
        assertTrue(original.contentEquals(fixture.key.encoded))
    }

    @Test
    fun onlyRawAndMeasurableHmacMaterialCanEstablishKeyStrength() {
        val wrapped = object : SecretKey by fixture.key {
            override fun getFormat() = "PKCS#8"
        }
        val unavailable = object : SecretKey by fixture.key {
            override fun getEncoded(): ByteArray? = null
        }
        for (key in listOf(wrapped, unavailable)) {
            assertEquals(Rejected.KEY_UNAVAILABLE, verifyBackup(fixture.zip().inputStream(), key, floor))
        }
    }

    @Test
    fun trustedFloorRejectsRollbackEvenWithCorrectTagAndNoCorruptFiles() {
        val backup = fixture.zip()
        assertEquals(Rejected.DOWNGRADE, check(backup, BackupFloor(2, 1L)))
        assertEquals(Rejected.DOWNGRADE, check(backup, BackupFloor(1, 33L)))
        assertEquals(Rejected.DOWNGRADE, check(fixture.zip(fixture.manifest(generation = 31))))
        assertEquals(Rejected.UNSUPPORTED_SCHEMA, check(fixture.zip(fixture.manifest(schema = 2))))
        assertEquals(Rejected.MALFORMED, check(fixture.zip(fixture.manifest(generation = -1L))))
        assertEquals(Rejected.MALFORMED, check(fixture.zip(fixture.manifest(schema = 0))))
    }

    @Test
    fun correctZipCrcDoesNotSubstituteForTheAuthenticatedHashOfEachFile() {
        val changed = fixture.items.take(1) + Item("b.csig", byteArrayOf(1, 3))
        assertEquals(Rejected.CONTENT, check(fixture.zip(files = changed)))
    }

    @Test
    fun longerAndShorterPayloadsAreContentMismatchesBeforeAnyPayloadIsConsumed() {
        val id = "a.pdf"
        for ((expected, actual) in listOf(0 to 1, 1 to 0, 8192 to 8193, 8193 to 8192)) {
            val signed = fixture.manifest(listOf(Item(id, ByteArray(expected))))
            val source = TrackingStream(fixture.zip(signed, listOf(Item(id, ByteArray(actual)))))
            assertEquals("$expected vs $actual", Rejected.CONTENT, verifyBackup(source, fixture.key, floor))
            assertEquals(30 + "manifest.dat".length + signed.size + 30 + id.length, source.bytesRead)
            assertEquals(1, source.closes)
        }
    }

    @Test
    fun payloadHeaderBeyondAbsoluteFileBudgetIsStillALimitRejection() {
        val signed = fixture.manifest()
        val archive = fixture.zip(signed)
        val payloadHeader = 30 + "manifest.dat".length + signed.size
        // Set both STORED size fields; a resource rejection must precede reading any payload.
        val oversized = 32 * 1024 * 1024 + 1
        ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(payloadHeader + 18, oversized)
            .putInt(payloadHeader + 22, oversized)
        assertEquals(Rejected.LIMIT, check(archive))
    }

    @Test
    fun rejectsIncompleteReorderedOrAdditionalRecordsEvenWithWorkingZipDirectory() {
        val files = fixture.items
        for (actual in listOf(files.take(1), files.reversed(), files + Item("third"), listOf(Item("a.pdf")))) {
            assertTrue(check(fixture.zip(files = actual)) is Rejected)
        }
        assertTrue(check(fixture.zip() + byteArrayOf(0)) is Rejected)
        assertTrue(check(fixture.zip(method = ZipEntry.DEFLATED)) is Rejected)
    }

    @Test
    fun authenticatedDescriptorSetMustBeUnambiguousAndNonempty() {
        val f = fixture
        val invalid = listOf("../file", ".", "/abs", "a\\b", "a/b", "a:b", "a\u0000", "a.", "A", "manifest.dat")
        for (id in invalid) {
            assertEquals(Rejected.MALFORMED, check(f.zip(f.manifest(listOf(Item(id))))))
        }
        assertEquals(Rejected.MALFORMED, check(f.zip(f.manifest(f.items + f.items))))
        assertEquals(Rejected.MALFORMED, check(f.zip(f.manifest(emptyList()), emptyList())))
        assertEquals(Rejected.MALFORMED, check(f.zip(f.manifest(extra = byteArrayOf(0)))))
    }

    @Test
    fun manifestBudgetsApplyBeforeReadingAnyFile() {
        val oversized = listOf(
            List(513) { Item("doc$it") },
            listOf(Item("a", declared = 32 * 1024 * 1024 + 1)),
            List(128) { Item("doc$it", declared = 32 * 1024 * 1024) },
            listOf(Item("a", declared = Int.MAX_VALUE)),
        )
        for (items in oversized) {
            assertEquals(Rejected.LIMIT, check(fixture.zip(fixture.manifest(items), emptyList())))
        }
        assertEquals(Rejected.LIMIT, check(fixture.zip(ByteArray(96 * 1024 + 1))))
    }

    @Test
    fun emptyFileAndLastAllowedFileHaveTheSameIntegrityRules() {
        val items = List(512) { Item("doc$it") }
        val archive = fixture.zip(fixture.manifest(items), items)
        assertEquals(Verified(1, 32, 512, 0L), check(archive))
    }

    @Test
    fun aTruncatedZipNeverVerifiesEvenAfterLastDataByte() {
        val bytes = fixture.zip()
        for (end in bytes.indices) {
            assertTrue("prefix $end", check(bytes.copyOf(end)) is Rejected)
        }
    }

    @Test
    fun everySingleByteMutationOfCanonicalZipIsDetected() {
        val bytes = fixture.zip()
        for (at in bytes.indices) {
            val copy = bytes.copyOf()
            copy[at] = (bytes[at].toInt() xor 1).toByte()
            assertTrue("offset $at", check(copy) is Rejected)
        }
    }

    @Test
    fun deterministicFileSetsAndChunkedStreamsIncludingSameLengthCorruption() {
        val random = Random(0x30BA)
        repeat(256) {
            val files = List(random.nextInt(1, 9)) { index ->
                Item("file$index", random.nextBytes(random.nextInt(1, 2048)))
            }
            val signed = fixture.manifest(files)
            val source = TrackingStream(fixture.zip(signed, files), chunk = random.nextInt(1, 129))
            val checked = verifyBackup(source, fixture.key, floor)
            assertEquals(Verified(1, 32, files.size, files.sumOf { it.bytes.size.toLong() }), checked)
            assertEquals(1, source.closes)
            val changed = files.random(random).bytes
            val at = random.nextInt(changed.size)
            changed[at] = (changed[at].toInt() xor 1).toByte()
            assertEquals(Rejected.CONTENT, check(fixture.zip(signed, files)))
        }
    }

    @Test
    fun sourceMustCloseExactlyOnceOnEarlyRejectionAndInputFailure() {
        val sources = listOf(
            TrackingStream(fixture.zip().copyOf(7)),
            TrackingStream(fixture.zip(), stall = true),
            TrackingStream(fixture.zip(), fail = true),
            TrackingStream(fixture.zip(fixture.manifest(generation = 12))),
            TrackingStream(fixture.zip(), failClose = true),
        )
        for (source in sources) {
            val report = verifyBackup(source, fixture.key, floor)
            assertTrue(report is Rejected)
            assertEquals(1, source.closes)
            assertTrue(!report.toString().contains("private-name"))
        }
    }

    @Test
    fun hashesTheFinalShortBlockAndNeverAsksForWholePayload() {
        val pages = Random(12).nextBytes(8192 * 3 + 1)
        val files = listOf(Item("report.pdf", pages))
        val manifest = fixture.manifest(files)
        val stream = TrackingStream(fixture.zip(manifest, files), chunk = 1_000_000)
        assertEquals(Verified(1, 32L, 1, pages.size.toLong()), verifyBackup(stream, fixture.key, floor))
        assertTrue(stream.maxRequest <= 8192)
        assertEquals(1, stream.closes)
        pages[pages.lastIndex] = (pages.last().toInt() xor 1).toByte()
        assertEquals(Rejected.CONTENT, check(fixture.zip(manifest, files)))
    }

    @Test
    fun aBadTagStopsBeforePayloadEvenForAnOtherwiseReadableArchive() {
        val signed = fixture.manifest().apply { this[lastIndex] = (last() + 1).toByte() }
        val archive = TrackingStream(fixture.zip(signed))
        assertEquals(Rejected.AUTHENTICATION, verifyBackup(archive, fixture.key, floor))
        assertEquals(30 + "manifest.dat".length + signed.size, archive.bytesRead)
        assertEquals(1, archive.closes)
    }

    @Test
    fun minimumIdentityAndLengthBoundariesAreCheckedIndependently() {
        val id = "a".repeat(128)
        val items = listOf(Item(id))
        val ok = fixture.manifest(items, generation = Long.MAX_VALUE)
        val max = BackupFloor(1, Long.MAX_VALUE)
        assertEquals(Verified(1, Long.MAX_VALUE, 1, 0), check(fixture.zip(ok, items), max))
        for (item in listOf(Item(""), Item(id + "a"), Item("bad", declared = -1))) {
            val body = fixture.manifest(listOf(item))
            assertEquals(Rejected.MALFORMED, check(fixture.zip(body)))
        }
    }

    private class TrackingStream(
        bytes: ByteArray,
        val chunk: Int = 17,
        val stall: Boolean = false,
        val fail: Boolean = false,
        val failClose: Boolean = false,
    ) : ByteArrayInputStream(bytes) {
        var closes = 0
        var maxRequest = 0
        val bytesRead get() = pos

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            maxRequest = maxOf(maxRequest, len)
            if (fail) throw IOException("private-name.pdf")
            if (stall) return 0
            return super.read(b, off, minOf(chunk, len))
        }

        override fun close() {
            closes++
            if (failClose) throw IOException("private-name.pdf")
            super.close()
        }
    }
}
