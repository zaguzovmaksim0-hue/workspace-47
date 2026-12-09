package dev.junta.firmamobile.certificate

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class Wave35CertificateDocumentMetadataTest {
    private lateinit var file: File
    private lateinit var provider: CloudProvider
    private lateinit var access: ContentResolverCertificateDocumentAccess
    private val uri = Uri.parse("content://$AUTHORITY/document/certificate")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        file = File.createTempFile("wave35-certificate", ".p12", context.cacheDir)
        provider = CloudProvider(file)
        provider.attachInfo(context, ProviderInfo().apply { authority = AUTHORITY })
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
        access = ContentResolverCertificateDocumentAccess(context.contentResolver)
    }

    @After
    fun tearDown() {
        file.delete()
    }

    @Test
    fun missingSizeColumnIsUnknown() {
        provider.columns = listOf(OpenableColumns.DISPLAY_NAME)
        provider.size = 0L // Not present in the returned cursor.
        assertSize(null)
    }

    @Test
    fun sqlNullSizeIsUnknownRatherThanEmpty() {
        provider.size = null
        assertSize(null)
    }

    @Test
    fun negativeSizeIsUnknown() {
        for (size in listOf(-1L, -42L, Long.MIN_VALUE)) {
            provider.size = size
            assertSize(null)
        }
    }

    @Test
    fun genuineZeroSizeIsRejected() {
        provider.size = 0L
        assertEmptyRejected()
    }

    private fun assertEmptyRejected() {
        assertThrows(IOException::class.java) { access.queryMetadata(uri) }
        assertEquals(
            CertificateSelectionResult.Failure(CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE),
            access.inspectCertificate(uri),
        )
    }

    @Test
    fun positiveSizesKeepTheirExactValueAndLimitIsInclusive() {
        for (size in listOf(1L, 4096L, Pkcs12Loader.MAX_INPUT_BYTES.toLong())) {
            provider.size = size
            assertSize(size)
        }
    }

    @Test
    fun oversizedMetadataStillFailsSelection() {
        for (size in listOf(Pkcs12Loader.MAX_INPUT_BYTES + 1L, Long.MAX_VALUE)) {
            provider.size = size
            assertEquals(size, access.queryMetadata(uri).size)
            assertEquals(
                CertificateSelectionResult.Failure(CertificateSelectionErrorCode.FILE_TOO_LARGE),
                access.inspectCertificate(uri),
            )
        }
    }

    @Test
    fun seededCursorConfigurationsPreserveUnknownEmptyAndPositiveSizeInvariant() {
        val random = Random(350135)
        val boundaryValues = listOf(null, Long.MIN_VALUE, -1L, 0L, 1L,
            Pkcs12Loader.MAX_INPUT_BYTES.toLong(), Pkcs12Loader.MAX_INPUT_BYTES + 1L, Long.MAX_VALUE)
        repeat(192) { iteration ->
            val hasSize = random.nextBoolean()
            provider.columns = buildList {
                add("unrelated")
                if (random.nextBoolean()) add(OpenableColumns.DISPLAY_NAME)
                if (hasSize) add(OpenableColumns.SIZE)
            }.shuffled(random)
            val rawSize = if (iteration % 3 == 0) random.nextLong() else boundaryValues.random(random)
            provider.size = rawSize
            val expectedSize = if (hasSize && rawSize != null && rawSize >= 0) rawSize else null
            when {
                expectedSize == 0L -> assertEmptyRejected()
                expectedSize != null && expectedSize > Pkcs12Loader.MAX_INPUT_BYTES -> {
                    assertEquals(expectedSize, access.queryMetadata(uri).size)
                    assertEquals(
                        CertificateSelectionResult.Failure(CertificateSelectionErrorCode.FILE_TOO_LARGE),
                        access.inspectCertificate(uri),
                    )
                }
                else -> assertSize(expectedSize)
            }
        }
    }

    @Test
    fun unknownMetadataAllowsBothPkcs12ExtensionsToReachTheLoader() = runBlocking {
        val bytes = TestCertificateFactory.validRsa()
        val password = TestCertificateFactory.password()
        val loader = Pkcs12Loader(Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC))
        try {
            file.writeBytes(bytes)
            provider.unknownDescriptorLength = true
            provider.mimeType = "application/octet-stream"
            for (extension in listOf("p12", "pfx")) {
                provider.name = "certificate.$extension"
                provider.columns = listOf(OpenableColumns.DISPLAY_NAME)
                provider.size = null
                assertLoads(loader, password)
                provider.columns = listOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME)
                assertLoads(loader, password)
                provider.size = -1L
                assertLoads(loader, password)
            }
        } finally {
            bytes.fill(0)
            password.fill('\u0000')
        }
    }

    @Test
    fun unknownDescriptorAndMetadataCannotBypassTheActualStreamLimit() = runBlocking {
        RandomAccessFile(file, "rw").use { it.setLength(Pkcs12Loader.MAX_INPUT_BYTES + 1L) }
        provider.size = null
        provider.unknownDescriptorLength = true
        val reference = (access.inspectCertificate(uri) as CertificateSelectionResult.Success).reference
        assertNull(reference.size)
        // When Android stat() still reports the oversized file, ContentResolver open() rejects it early.
        assertThrows(IOException::class.java) { access.open(uri).close() }
        // Even for a pipe-backed descriptor with no stat size, Pkcs12Loader caps the actual stream.
        val pipeAccess = object : CertificateDocumentAccess by access {
            override fun open(uri: Uri) = file.inputStream()
        }
        val password = TestCertificateFactory.password()
        try {
            val result = pipeAccess.loadReferenced(Pkcs12Loader(), reference, password)
            assertEquals(CertificateLoadResult.Failure(CertificateErrorCode.FILE_TOO_LARGE), result)
        } finally {
            password.fill('\u0000')
        }
    }

    @Test
    fun knownDescriptorLengthStillRejectsEmptyAndOversizedFilesDespiteUnknownMetadata() {
        provider.size = null
        assertSize(null)
        assertThrows(IOException::class.java) { access.open(uri).close() }
        RandomAccessFile(file, "rw").use { it.setLength(Pkcs12Loader.MAX_INPUT_BYTES + 1L) }
        assertThrows(IOException::class.java) { access.open(uri).close() }
    }

    private fun assertSize(expected: Long?) {
        assertEquals(expected, access.queryMetadata(uri).size)
        val result = access.inspectCertificate(uri) as CertificateSelectionResult.Success
        assertEquals(expected, result.reference.size)
    }

    private suspend fun assertLoads(loader: Pkcs12Loader, password: CharArray) {
        val reference = (access.inspectCertificate(uri) as CertificateSelectionResult.Success).reference
        assertNull(reference.size)
        val loaded = access.loadReferenced(loader, reference, password)
        assertTrue(loaded is CertificateLoadResult.Success)
        assertEquals("Persona de Prueba", (loaded as CertificateLoadResult.Success).identity.summary.ownerName)
    }

    private class CloudProvider(private val file: File) : ContentProvider() {
        var columns = listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        var size: Long? = null
        var name = "certificate.p12"
        var mimeType = "application/x-pkcs12"
        var unknownDescriptorLength = false

        override fun onCreate() = true
        override fun getType(uri: Uri) = mimeType

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ) = MatrixCursor(columns.toTypedArray()).apply {
            addRow(columns.map<String, Any?> { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> name
                    OpenableColumns.SIZE -> size
                    else -> "ignored"
                }
            }.toTypedArray())
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            assertEquals("r", mode)
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            if (!unknownDescriptorLength) return AssetFileDescriptor(descriptor, 0, file.length())
            // Simulate a cloud descriptor with no stat size, but use a deterministic file-backed stream.
            return object : AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH) {
                override fun getLength(): Long = AssetFileDescriptor.UNKNOWN_LENGTH
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private companion object {
        const val AUTHORITY = "dev.junta.firmamobile.wave35.cloud"
    }
}
