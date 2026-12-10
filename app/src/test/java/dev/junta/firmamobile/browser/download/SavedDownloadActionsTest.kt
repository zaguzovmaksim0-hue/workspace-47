package dev.junta.firmamobile.browser.download

import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class SavedDownloadActionsTest {
    @Test fun onlyCompletedDocumentsCanGrantReadAccessForAnyStateOrMediaType() {
        val random = Random(0x5A7ED)
        val schemes = listOf("content", "https", "file", "data", "")
        val types = listOf(null, "", "*/*", "TEXT/XML", "application/pdf", "text/plain\r\n", "pdf")
        for (state in DocumentDownloadState.entries) for (scheme in schemes) for (type in types) {
            val uri = Uri.parse("$scheme://receipts.example/document/" + random.nextInt(10_000))
            val size = random.nextLong(1, DocumentDownloadPlan.MAX_BYTES + 1)
            val saved = SavedDownloadActions.confirmed(uri, "Factura.pdf", type, size)
            val visible = DownloadPresentation(state, size, saved = saved).saved
            assertEquals(state == DocumentDownloadState.SAVED && scheme == "content", visible != null)
            if (visible != null) {
                val mime = when (type) {
                    "TEXT/XML" -> "text/xml"
                    else -> "application/pdf"
                }
                assertIntents(visible, uri, mime)
            }
        }
        val invalid = listOf("content:", "content:///document/test", "content://provider")
        for (address in invalid) assertNull(SavedDownloadActions.confirmed(Uri.parse(address), null, null, 1))
    }

    @Test fun genericProviderMimeOpensFacturaPdfAndSharesWithReadOnlyGrant() {
        val uri = Uri.parse("content://receipts.example/document/factura")
        val saved = requireNotNull(
            SavedDownloadActions.confirmed(uri, "Factura.pdf", "application/octet-stream", 123),
        )
        assertEquals("Factura.pdf", saved.displayName)
        assertIntents(saved, uri, "application/pdf")
    }

    @Test fun activeProviderMimeTypesAreDowngradedToOctetStreamEvenWithPdfDisplayName() {
        val activeMimes = listOf(
            "text/html",
            "text/html; charset=utf-8",
            "application/xhtml+xml",
            "image/svg+xml",
            "text/javascript",
            "application/javascript",
            "application/vnd.android.package-archive",
            "application/x-sh",
            "application/java-archive",
        )
        val uri = Uri.parse("content://receipts.example/document/active")
        for (mime in activeMimes) {
            val saved = requireNotNull(SavedDownloadActions.confirmed(uri, "Factura.pdf", mime, 64))
            assertIntents(saved, uri, "application/octet-stream")
        }
    }

    @Test fun spanishEadminDocumentMatrixPreservesMimeAndDisplayNameForOpenAndShare() {
        val matrix = listOf(
            Triple("justificante.pdf", "application/pdf", "application/pdf"),
            Triple("declaracion.xml", "application/xml", "application/xml"),
            Triple("declaracion.xml", "text/xml", "text/xml"),
            Triple("firma.xsig", "application/xml", "application/xml"),
            Triple("firma.csig", "application/pkcs7-signature", "application/pkcs7-signature"),
            Triple("firma.p7s", "application/pkcs7-signature", "application/pkcs7-signature"),
            Triple("expediente.zip", "application/zip", "application/zip"),
        )
        for ((index, entry) in matrix.withIndex()) {
            val (name, providerType, expectedMime) = entry
            val uri = Uri.parse("content://receipts.example/document/eadmin/$index")
            val saved = requireNotNull(SavedDownloadActions.confirmed(uri, name, providerType, 128))
            assertEquals(name, saved.displayName)
            assertIntents(saved, uri, expectedMime)
        }
    }

    @Test fun providerMimeAndValidatedFinalExtensionDetermineBothIntentsSeed2605() {
        val random = Random(2605)
        val names = listOf(
            null to false, "" to false, " " to false,
            "Factura.pdf" to true, "Justificante_AEAT.PDF" to true,
            "justificante.2026.PDF" to true, "Resolución: final.pDf" to true,
            "領収書.pdf" to true, "receipt.pdf.exe" to false, "receipt.xml" to false,
            ".pdf" to false, ".hidden.pdf" to false, "receipt.pdf." to false,
            "receipt..pdf" to false, " .pdf" to false, "receipt.pdf " to false,
            "receipt/path.pdf" to false, "receipt\\path.pdf" to false,
            "receipt\n.pdf" to false, "receipt\u0000.pdf" to false,
            "receipt\u202E.pdf" to false, "receipt\u2028.pdf" to false,
            "receipt．pdf" to false, ("x".repeat(513) + ".pdf") to false,
        ) + List(12) {
            val extension = "pdf".map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            "Justificante_á_${random.nextInt(10_000)}.$extension" to true
        }
        val types = listOf(
            null to null, "" to null, " " to null,
            "application/octet-stream" to null, " APPLICATION/OCTET-STREAM " to null,
            "*/*" to null, "application/*" to null, "pdf" to null,
            "application/" to null, "application/." to null, "text/plain\r\n" to null,
            ("a".repeat(128) + "/pdf") to null,
            "application/pdf" to "application/pdf", "TEXT/XML" to "text/xml",
            " application/xml " to "application/xml", "image/png" to "image/png",
            "application/vnd.example+json" to "application/vnd.example+json",
        )
        for ((name, pdfHint) in names.shuffled(random)) {
            for ((providerType, concrete) in types.shuffled(random)) {
                val uri = Uri.parse("content://receipts.example/document/${random.nextInt(100_000)}")
                val size = random.nextLong(0, DocumentDownloadPlan.MAX_BYTES + 1)
                val saved = requireNotNull(SavedDownloadActions.confirmed(uri, name, providerType, size))
                val expected = concrete ?: if (pdfHint) "application/pdf" else "application/octet-stream"
                assertEquals(size, saved.bytes)
                assertIntents(saved, uri, expected)
            }
        }
    }

    @Test fun selectedProviderNameAndMimeAreUsedOnlyAfterSaveAndNoActionRefetches() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = Files.createTempDirectory("saved-actions").toFile()
        val provider = ReceiptProvider(File(directory, "output"))
        provider.attachInfo(context, ProviderInfo().apply { authority = "saved-actions.example" })
        ShadowContentResolver.registerProviderInternal("saved-actions.example", provider)
        val uri = Uri.parse("content://saved-actions.example/document/1")
        val body = "%PDF-synthetic receipt".toByteArray()
        val plan = requireNotNull(DocumentDownloadPlan.create(
            "https://sede.example/page", "https://sede.example/file", "sugerido.bin", null, -1, "test",
        ))
        var fetches = 0
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = DocumentDownloadModel(plan, directory) { _, _, _ ->
            fetches++
            val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
            StagedDocument(File(directory, "staged.part").apply { writeBytes(body) }, body.size.toLong(), hash)
        }
        try {
            model.start(); awaitState(model, DocumentDownloadState.READY)
            assertTrue(model.beginPicker()); model.pickerCancelled()
            assertEquals(DocumentDownloadState.READY, model.state); assertNull(model.saved)
            model.save(uri, context.contentResolver) // Late picker result after cancellation has no authority.
            assertNull(model.saved); assertFalse(provider.output.exists())
            assertTrue(model.beginPicker()); model.save(uri, context.contentResolver)
            awaitState(model, DocumentDownloadState.SAVED)
            val saved = requireNotNull(model.saved)
            assertEquals("Resolución: final.pdf", saved.displayName); assertEquals(body.size.toLong(), saved.bytes)
            assertArrayEquals(body, provider.output.readBytes())
            for (action in SavedDownloadAction.entries) {
                assertFalse(saved.launch(action) { throw ActivityNotFoundException("no synthetic handler") })
                assertFalse(saved.launch(action) { throw SecurityException("no synthetic handler") })
                assertEquals(DocumentDownloadState.SAVED, model.state)
            }
            assertIntents(saved, uri, "application/pdf")
            model.start(); assertFalse(model.beginPicker()); assertEquals(1, fetches)
            model.cancel(); assertNull(model.saved)
        } finally {
            model.cancel(); directory.deleteRecursively(); Dispatchers.resetMain()
        }
    }

    @Suppress("DEPRECATION")
    private fun assertIntents(saved: SavedDownloadActions, uri: Uri, mime: String) {
        for (action in SavedDownloadAction.entries) {
            var captured: Intent? = null
            assertTrue(saved.launch(action) { captured = it })
            val outer = requireNotNull(captured)
            val inner = if (action == SavedDownloadAction.OPEN) {
                assertEquals(Intent.ACTION_VIEW, outer.action); assertEquals(uri, outer.data); outer
            } else {
                assertEquals(Intent.ACTION_CHOOSER, outer.action)
                checkNotNull(outer.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)).also {
                    assertEquals(Intent.ACTION_SEND, it.action)
                    assertEquals(uri, it.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                }
            }
            val extraGrants = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            assertEquals(0, outer.flags and extraGrants)
            assertEquals(mime, inner.type); assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, inner.flags)
            assertEquals(1, inner.clipData!!.itemCount); assertEquals(uri, inner.clipData!!.getItemAt(0).uri)
        }
    }

    private fun awaitState(model: DocumentDownloadModel, expected: DocumentDownloadState) = runBlocking {
        withTimeout(5_000) { while (model.state != expected) delay(10) }
    }

    private class ReceiptProvider(val output: File) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/pdf"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?,
            order: String?): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
            addRow(arrayOf("Resolución: final.pdf"))
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)
    }
}
