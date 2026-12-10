package dev.junta.firmamobile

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
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.download.StagedDocument
import dev.junta.firmamobile.certificate.CertificateCatalogException
import dev.junta.firmamobile.certificate.CertificateDocumentAccess
import dev.junta.firmamobile.certificate.CertificateDocumentMetadata
import dev.junta.firmamobile.certificate.CertificateReferenceCatalogCodec
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.certificate.CertificateSelectionErrorCode
import dev.junta.firmamobile.certificate.CertificateSelectionResult
import dev.junta.firmamobile.certificate.KeystorePlacement
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.buildSigningKeyProtection
import dev.junta.firmamobile.ui.ContentResolverSaveDestination
import dev.junta.firmamobile.ui.openEmptyLocalSigningOutput
import dev.junta.firmamobile.ui.withPreviewTempFile
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave40StorageSafCatalogHardeningTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    @Test
    fun localSigningSaveRefusesNonEmptyAndUnknownFilesWithoutTruncating() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val targetFile = temporaryFolder.newFile("existing.csig").apply { writeText("KEEP-EXISTING-DATA") }
        val provider = SafSaveFixtureProvider(targetFile)
        provider.attachInfo(context, ProviderInfo().apply { authority = SAF_AUTHORITY })
        ShadowContentResolver.registerProviderInternal(SAF_AUTHORITY, provider)
        val sourceUri = Uri.parse("content://$SAF_AUTHORITY/source")
        val targetUri = Uri.parse("content://$SAF_AUTHORITY/target")

        // Column order ignored by provider: SIZE is at column 1, not column 0.
        provider.columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        provider.rowValues = arrayOf<Any?>("existing.csig", targetFile.length())
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, targetUri, sourceUri)
        }
        assertEquals(0, provider.openCount)
        assertEquals("KEEP-EXISTING-DATA", targetFile.readText())

        // Missing/null SIZE must not truncate an existing non-empty file via "wt".
        provider.columns = arrayOf(OpenableColumns.SIZE)
        provider.rowValues = arrayOf<Any?>(null)
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, targetUri, sourceUri)
        }
        assertEquals(listOf("wa"), provider.openModes)
        assertEquals("KEEP-EXISTING-DATA", targetFile.readText())

        // Stale SIZE == 0 must still fail closed when the actual descriptor is non-empty.
        provider.rowValues = arrayOf<Any?>(0L)
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, targetUri, sourceUri)
        }
        assertEquals("KEEP-EXISTING-DATA", targetFile.readText())

        // Non-content or same-as-source URIs are rejected before querying.
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, Uri.parse("file:///tmp/out.csig"), sourceUri)
        }
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, sourceUri, sourceUri)
        }

        // Fatal Errors from metadata queries must propagate instead of falling back to null.
        provider.queryError = AssertionError("synthetic-fatal")
        assertThrows(AssertionError::class.java) {
            openEmptyLocalSigningOutput(context, targetUri, sourceUri)
        }
        provider.queryError = null
    }

    @Test
    fun localSigningSaveAllowsEmptyAppendAndRejectsUnknownStatSize() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val emptyFile = temporaryFolder.newFile("fresh.csig")
        val provider = SafSaveFixtureProvider(emptyFile).apply {
            columns = arrayOf(OpenableColumns.SIZE)
            rowValues = arrayOf<Any?>(null)
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = SAF_AUTHORITY_EMPTY })
        ShadowContentResolver.registerProviderInternal(SAF_AUTHORITY_EMPTY, provider)
        val sourceUri = Uri.parse("content://$SAF_AUTHORITY_EMPTY/source")
        val targetUri = Uri.parse("content://$SAF_AUTHORITY_EMPTY/target")

        // Unknown descriptor statSize (-1L) fails closed without writing.
        assertThrows(IllegalArgumentException::class.java) {
            openEmptyLocalSigningOutput(context, targetUri, sourceUri, descriptorSize = { -1L })
        }
        assertEquals(0L, emptyFile.length())

        // Confirmed empty descriptor succeeds via "wa".
        val output = openEmptyLocalSigningOutput(context, targetUri, sourceUri)
        output.stream.use { it.write(byteArrayOf(1, 2, 3)) }
        assertEquals(listOf<Byte>(1, 2, 3), emptyFile.readBytes().toList())
        assertTrue(provider.openModes.all { it == "wa" })
    }

    @Test
    fun catalogWriteAndSelectClassifyAlreadySavedAndCapacityWhenNoActiveEntry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(temporaryFolder.root, "catalog-invariants.preferences_pb")
        }
        val store = PreferencesCertificateReferenceStore(dataStore)
        repeat(CertificateReferenceCatalogCodec.MAX_ENTRIES) { index ->
            store.add(reference("saved-$index"))
        }
        val fullBefore = store.readCatalog()
        assertEquals(null, fullBefore.activeId)
        assertEquals(CertificateReferenceCatalogCodec.MAX_ENTRIES, fullBefore.entries.size)

        // Direct store.write() throws typed CertificateCatalogException instead of generic IllegalArgumentException.
        val dupError = assertThrows(CertificateCatalogException::class.java) {
            runBlocking { store.write(reference("saved-0")) }
        }
        assertEquals(CertificateSelectionErrorCode.ALREADY_SAVED, dupError.code)

        val fullError = assertThrows(CertificateCatalogException::class.java) {
            runBlocking { store.write(reference("overflow")) }
        }
        assertEquals(CertificateSelectionErrorCode.CATALOG_FULL, fullError.code)
        assertEquals(fullBefore, store.readCatalog())

        // Repository.select() surfaces ALREADY_SAVED and CATALOG_FULL cleanly and reconciles grants.
        val access = RecordingDocumentAccess()
        val repository = CertificateRepository(access, store, Pkcs12Loader(), Dispatchers.IO)

        val alreadySaved = repository.select(uri("saved-0")) as CertificateSelectionResult.Failure
        assertEquals(CertificateSelectionErrorCode.ALREADY_SAVED, alreadySaved.code)
        assertTrue(access.released.isEmpty())

        val catalogFull = repository.select(uri("overflow")) as CertificateSelectionResult.Failure
        assertEquals(CertificateSelectionErrorCode.CATALOG_FULL, catalogFull.code)
        assertEquals(listOf(uri("overflow")), access.released)
        assertEquals(fullBefore, store.readCatalog())
    }

    @Test
    fun coldStartCacheSweepPrunesOrphansWhilePreservingActiveAndUnrelatedFiles() {
        val cacheDir = temporaryFolder.newFolder("cache")
        val browserDocs = File(cacheDir, "browser-documents").apply { mkdirs() }
        val orphanPart = File(browserDocs, "document-orphan.part").apply { writeText("secret-download") }
        val unrelatedDoc = File(browserDocs, "keep.txt").apply { writeText("unrelated") }
        val activePart = StagedDocument.createFile(browserDocs).apply { writeText("active-download") }
        val orphanPreview = File(cacheDir, "pdf-preview-12345.tmp").apply { writeText("secret-pdf") }
        val unrelatedCache = File(cacheDir, "other-cache.tmp").apply { writeText("keep") }
        val outsideTarget = temporaryFolder.newFile("outside-target.txt").apply { writeText("do-not-delete") }
        val symlinkPreview = File(cacheDir, "pdf-preview-symlink.tmp").toPath()
        Files.createSymbolicLink(symlinkPreview, outsideTarget.toPath())

        try {
            var activePreviewFile: File? = null
            withPreviewTempFile(cacheDir) { activePreview ->
                activePreviewFile = activePreview
                activePreview.writeText("in-flight-pdf")

                sweepOrphanedCacheFiles(cacheDir)

                assertFalse(orphanPart.exists())
                assertFalse(orphanPreview.exists())
                assertTrue(activePart.exists())
                assertTrue(activePreview.exists())
                assertTrue(unrelatedDoc.exists())
                assertTrue(unrelatedCache.exists())
                assertTrue(outsideTarget.exists())
                assertTrue(Files.isSymbolicLink(symlinkPreview))
            }
            assertFalse(checkNotNull(activePreviewFile).exists())
        } finally {
            StagedDocument.abandon(activePart)
        }
    }

    @Test
    fun afirmaSaveDestinationEnforcesContentSchemeAndAuthority() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val destination = ContentResolverSaveDestination(context.contentResolver)

        val invalidUris = listOf(
            "file:///sdcard/out.pdf",
            "https://example.invalid/out.pdf",
            "content:///no-authority",
        )
        for (invalid in invalidUris) {
            val uri = Uri.parse(invalid)
            assertThrows(IllegalArgumentException::class.java) { destination.displayName(uri) }
            assertThrows(IllegalArgumentException::class.java) { destination.open(uri) }
        }
    }

    @Test
    fun signingKeyProtectionRequiresUnlockedDeviceOnApi28Plus() {
        val defaultProtection = buildSigningKeyProtection(KeystorePlacement.DEFAULT)
        assertEquals(KeyProperties.PURPOSE_SIGN, defaultProtection.purposes)
        assertFalse(defaultProtection.isUserAuthenticationRequired)
        assertTrue(defaultProtection.isUnlockedDeviceRequired)
        assertTrue(KeyProperties.DIGEST_SHA512 in defaultProtection.digests)

        val strongBoxProtection = buildSigningKeyProtection(KeystorePlacement.STRONGBOX)
        assertEquals(KeyProperties.PURPOSE_SIGN, strongBoxProtection.purposes)
        assertFalse(strongBoxProtection.isUserAuthenticationRequired)
        assertTrue(strongBoxProtection.isUnlockedDeviceRequired)
        assertEquals(
            setOf(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256),
            strongBoxProtection.digests.toSet(),
        )
    }

    private fun uri(name: String) = Uri.parse("content://documents/$name")

    private fun reference(name: String) =
        StoredCertificateReference(uri(name), "$name.p12", "application/x-pkcs12", 100L, null)

    private class RecordingDocumentAccess : CertificateDocumentAccess {
        val persisted = mutableListOf<Uri>()
        val released = mutableListOf<Uri>()

        override fun queryMetadata(uri: Uri) =
            CertificateDocumentMetadata("${uri.lastPathSegment}.p12", "application/x-pkcs12", 100L)

        override fun takePersistableReadPermission(uri: Uri) {
            persisted += uri
        }

        override fun releasePersistableReadPermission(uri: Uri) {
            released += uri
        }

        override fun open(uri: Uri): InputStream = error("unused")
    }

    private class SafSaveFixtureProvider(private val targetFile: File) : ContentProvider() {
        var columns: Array<String> = arrayOf(OpenableColumns.SIZE)
        var rowValues: Array<Any?> = arrayOf(0L)
        var queryError: Throwable? = null
        var openCount = 0
        val openModes = mutableListOf<String>()

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            queryError?.let { throw it }
            return MatrixCursor(columns).apply { addRow(rowValues) }
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            openCount++
            openModes += mode
            val flags = if (mode == "wa") {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_APPEND
            } else {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            }
            return AssetFileDescriptor(
                ParcelFileDescriptor.open(targetFile, flags),
                0,
                AssetFileDescriptor.UNKNOWN_LENGTH,
            )
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private companion object {
        const val SAF_AUTHORITY = "w40-local-signing-saf"
        const val SAF_AUTHORITY_EMPTY = "w40-local-signing-saf-empty"
    }
}
