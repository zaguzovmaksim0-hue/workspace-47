package dev.junta.firmamobile.ui.offlineverification

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.verification.OfflineCmsFixtures
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave26SafOfflineDocumentTest {
    @Test
    fun unsupportedSizeQueryDoesNotPreventVerificationOfSignedReceipt() {
        val receipt = OfflineCmsFixtures.signed(byteArrayOf(42), listOf(OfflineCmsFixtures.signer()))
        withProvider(Metadata.UNSUPPORTED, receipt) { provider, source ->
            val bytes = BoundedOfflineDocument.read(source, OfflineInputKind.CMS) {}
            assertArrayEquals(receipt, bytes)
            assertEquals(OfflineCmsStatus.VERIFIED, OfflineCmsVerifier.verify(bytes).status)
            assertEquals(1, provider.opens)
        }
    }

    @Test
    fun seededProviderMatrixPreservesUnknownSizeAndBoundedReads() {
        val random = Random(2603)
        repeat(4) {
            for (metadata in Metadata.entries.shuffled(random)) {
                val bytes = random.nextBytes(random.nextInt(1, 4097))
                withProvider(metadata, bytes) { provider, source ->
                    val expected = when (metadata) {
                        Metadata.VALID -> bytes.size.toLong()
                        Metadata.ZERO -> 0L
                        Metadata.OVERSIZED -> Long.MAX_VALUE
                        else -> null
                    }
                    assertEquals(metadata.name, expected, source.declaredSize())
                    if (metadata == Metadata.OVERSIZED) {
                        assertThrows(OfflineInputTooLargeException::class.java) {
                            BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                        }
                        assertEquals(0, provider.opens)
                    } else {
                        assertArrayEquals(bytes, BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {})
                        assertEquals(1, provider.opens)
                    }
                }
            }
        }
        // The descriptor also omits its length, so the stream cap itself must reject.
        for (metadata in listOf(Metadata.UNSUPPORTED, Metadata.NULL).shuffled(random)) {
            withProvider(metadata, byteArrayOf(17)) { provider, source ->
                RandomAccessFile(provider.file, "rw").use {
                    it.setLength(OfflineInputKind.ORIGINAL.maxBytes.toLong() + random.nextInt(1, 1024))
                }
                provider.unknownDescriptorLength = true
                var checks = 0
                assertThrows(OfflineInputTooLargeException::class.java) {
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) { checks++ }
                }
                assertTrue("Actual stream must have been read", checks > 3)
                assertEquals(1, provider.opens)
            }
        }
    }

    @Test
    fun unknownAssetLengthIsNotReplacedByStatSize() {
        withProvider(Metadata.NULL, byteArrayOf(17, 42)) { provider, source ->
            provider.unknownDescriptorLength = true
            source.open().use { document ->
                assertNull(document.declaredSize)
                assertArrayEquals(byteArrayOf(17, 42), document.stream.readBytes())
            }
            assertEquals(1, provider.opens)
        }
    }

    @Test
    fun accessFailuresAndCancellationAreNotTreatedAsUnknownMetadata() {
        val random = Random(2603)
        val failures = listOf(SecurityException(), CancellationException(), IllegalStateException())
        for (failure in failures.shuffled(random)) {
            withProvider(Metadata.VALID, byteArrayOf(9)) { provider, source ->
                provider.queryFailure = failure
                assertThrows(failure.javaClass) {
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                }
                assertEquals(0, provider.opens)
            }
            withProvider(Metadata.VALID, byteArrayOf(9)) { provider, source ->
                provider.cursorFailure = failure
                assertThrows(failure.javaClass) {
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                }
                assertEquals(0, provider.opens)
            }
        }
        for (failure in listOf(SecurityException(), CancellationException(), FileNotFoundException())) {
            withProvider(Metadata.UNSUPPORTED, byteArrayOf(9)) { provider, source ->
                provider.openFailure = failure
                assertThrows(failure.javaClass) {
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {}
                }
                assertEquals(1, provider.opens)
            }
        }
        withProvider(Metadata.NULL, byteArrayOf(9)) { provider, source ->
            assertThrows(CancellationException::class.java) {
                BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {
                    if (provider.opens > 0) throw CancellationException()
                }
            }
            assertEquals(1, provider.opens)
        }
    }

    @Test
    fun unsupportedCursorAccessClosesCursorAndNonContentUriStillFails() {
        for (failure in listOf(IllegalArgumentException(), UnsupportedOperationException())) {
            withProvider(Metadata.VALID, byteArrayOf(9)) { provider, source ->
                provider.cursorFailure = failure
                assertNull(source.declaredSize())
                assertArrayEquals(byteArrayOf(9), BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) {})
                assertEquals(1, provider.opens)
            }
        }
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val source = SafOfflineDocument(resolver, Uri.parse("file:///receipt"))
        assertThrows(IllegalArgumentException::class.java) { source.declaredSize() }
        assertThrows(IllegalArgumentException::class.java) { source.open() }
    }

    private fun withProvider(
        metadata: Metadata,
        bytes: ByteArray,
        block: (FixtureProvider, SafOfflineDocument) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = Files.createTempFile("wave26-offline-", ".bin").toFile()
        val provider = FixtureProvider(file, metadata)
        try {
            file.writeBytes(bytes)
            val authority = "wave26-offline-fixture"
            provider.attachInfo(context, ProviderInfo().apply { this.authority = authority })
            ShadowContentResolver.registerProviderInternal(authority, provider)
            block(provider, SafOfflineDocument(context.contentResolver, Uri.parse("content://$authority/receipt")))
            assertTrue("Every returned cursor must close", provider.cursors.all { it.isClosed })
            assertTrue("Every opened descriptor must close", provider.descriptors.all { !it.valid() })
        } finally {
            file.delete()
        }
    }

    private enum class Metadata {
        UNSUPPORTED, ILLEGAL_ARGUMENT, ABSENT, EMPTY, NULL_CURSOR, NULL, NEGATIVE, STRING, FLOAT, BLOB,
        VALID, ZERO, OVERSIZED,
    }

    private class FixtureProvider(val file: File, private val metadata: Metadata) : ContentProvider() {
        val cursors = mutableListOf<Cursor>()
        val descriptors = mutableListOf<FileDescriptor>()
        var opens = 0
        var queryFailure: RuntimeException? = null
        var cursorFailure: RuntimeException? = null
        var openFailure: Exception? = null
        var unknownDescriptorLength = false

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            assertEquals(listOf(OpenableColumns.SIZE), projection?.toList())
            queryFailure?.let { throw it }
            when (metadata) {
                Metadata.UNSUPPORTED -> throw UnsupportedOperationException()
                Metadata.ILLEGAL_ARGUMENT -> throw IllegalArgumentException()
                Metadata.NULL_CURSOR -> return null
                else -> Unit
            }
            val columns = if (metadata == Metadata.ABSENT) arrayOf("other") else arrayOf(OpenableColumns.SIZE)
            return object : MatrixCursor(columns) {
                override fun getType(column: Int): Int {
                    cursorFailure?.let { throw it }
                    return super.getType(column)
                }
            }.apply {
                if (metadata != Metadata.EMPTY) addRow(arrayOf(metadataValue()))
                cursors.add(this)
            }
        }

        private fun metadataValue(): Any? = when (metadata) {
            Metadata.NULL -> null
            Metadata.NEGATIVE -> -7L
            Metadata.STRING -> "123"
            Metadata.FLOAT -> 12.5
            Metadata.BLOB -> byteArrayOf(1)
            Metadata.ZERO -> 0L
            Metadata.OVERSIZED -> Long.MAX_VALUE
            else -> file.length()
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            assertEquals("r", mode)
            opens++
            openFailure?.let { throw it }
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val fd = descriptor.fileDescriptor
            assertTrue(fd.valid())
            descriptors.add(fd)
            return if (unknownDescriptorLength) {
                // The regular file can report a stat size despite its unknown declared asset length.
                AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
            } else {
                AssetFileDescriptor(descriptor, 0, file.length())
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
