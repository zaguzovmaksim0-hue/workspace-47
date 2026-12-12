package dev.junta.firmamobile.browser.upload

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.browser.BrowserFileChooser
import dev.junta.firmamobile.browser.UploadPermissionGate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SmartUploadChooserTest {
    private val app = RuntimeEnvironment.getApplication()
    private val view = WebView(app)
    private val worker = UploadPermissionGate()
    private val images = listOf("content://gallery.example/1", "content://gallery.example/2").map(Uri::parse)
    private val grants = images.toMutableSet()
    private val replies = mutableListOf<List<Uri>?>()
    private val launched = mutableListOf<Intent>()
    private val assistant = SmartUploadAssistant(app, worker) { it in grants }
    private val editor get() = checkNotNull(assistant.current)
    private var epoch = 3L
    private val chooser = BrowserFileChooser(
        { epoch }, { it === view }, { it in grants }, { launched.add(it) }, worker,
    ).apply { smartUpload = assistant }

    @Before fun init() {
        PDFBoxResourceLoader.init(app)
        // Rebind AndroidX’s path cache to this test’s real manifest and isolated cacheDir.
        val info = app.packageManager.resolveContentProvider("${app.packageName}.smartupload", PackageManager.GET_META_DATA)
        Robolectric.buildContentProvider(SmartUploadFileProvider::class.java).create(checkNotNull(info))
        images.forEachIndexed { i, uri ->
            val picture = Bitmap.createBitmap(640 + i * 10, 480, Bitmap.Config.ARGB_8888)
            picture.eraseColor(if (i == 0) Color.RED else Color.BLUE)
            val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            picture.recycle()
            shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes.toByteArray()))
        }
    }

    @After fun close() {
        chooser.close()
        worker.drain()
        view.destroy()
    }

    @Test fun unrelatedAndAmbiguousFieldsStillOpenTheirExactPickerImmediately() {
        for (type in listOf("image/*", ".xsig", ".pdfx", "text/plain", "image/jpeg", "application/octet-stream")) {
            open(type)
            assertNull(assistant.current)
            val intent = launched.removeAt(0)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
            chooser.deliver(Activity.RESULT_CANCELED, null)
        }
        for (type in listOf("", "*/*", ".PDF", " application/pdf ", "image/jpeg,.pdf", "application/*")) {
            open(type)
            assertNotNull(assistant.current)
            editor.cancel()
        }
        assertTrue(launched.isEmpty())
        assertEquals(List<List<Uri>?>(12) { null }, replies)
    }

    @Test fun originalFilePathDoesNotChangeTheFieldsMimeHintsOrCallback() {
        open(".pdf,.jpg", multiple = true)
        val sheet = editor
        sheet.useFile()
        sheet.useFile()
        val intent = launched.single()
        assertEquals(listOf("application/pdf", "image/jpeg"), intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        chooser.deliver(Activity.RESULT_OK, Intent().setData(images.first()))
        worker.drain()
        assertEquals(listOf(listOf(images.first())), replies)
        assertFalse(chooser.pickerBusy)
    }

    // API 28 exercises the real provider without Robolectric 4.17's JDK 21 descriptor-close interceptor.
    @Test @Config(sdk = [28]) fun onlyAnExplicitApprovalOfTheChosenBudgetCanReturnOneVerifiedMultipagePdf() {
        open()
        pickBoth()
        assertEquals(2, editor.state.pages.size)
        assertTrue(chooser.pickerBusy)
        editor.prepare()
        editor.attach()
        worker.drain()
        assertNull(editor.state.draft)
        assertTrue(replies.isEmpty())
        editor.select(UploadLimit.Small)
        editor.prepare()
        worker.drain()
        val draft = checkNotNull(editor.state.draft)
        assertTrue(draft.bytes in 1L until 2_000_000L)
        assertTrue(replies.isEmpty())
        val sheet = editor
        sheet.attach()
        sheet.attach()
        worker.drain()
        val output = checkNotNull(replies.single()).single()
        assertEquals("${app.packageName}.smartupload", output.authority)
        assertEquals("pdf", output.pathSegments.first())
        assertEquals("application/pdf", app.contentResolver.getType(output))
        assertFalse(chooser.pickerBusy)
        // Another file field on the same page must not destroy a previous attachment.
        open(".txt")
        chooser.deliver(Activity.RESULT_CANCELED, null)
        val bytes = checkNotNull(app.contentResolver.openInputStream(output)).use { it.readBytes() }
        assertEquals(draft.bytes, bytes.size.toLong())
        PDDocument.load(bytes).use { assertEquals(2, it.numberOfPages) }
        val existing = checkNotNull(app.contentResolver.openInputStream(output))
        epoch++
        chooser.cancel()
        worker.drain()
        existing.use { assertTrue(bytes.contentEquals(it.readBytes())) }
        assertFalse(File(app.cacheDir, "smart-upload").walkTopDown().any { it.isFile })
    }

    @Test fun providerCannotExposeScratchSpaceOrAppFiles() {
        val authority = "${app.packageName}.smartupload"
        val info = checkNotNull(app.packageManager.resolveContentProvider(authority, 0))
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        for (file in listOf(File(app.filesDir, "a"), File(app.cacheDir, "a"), File(app.cacheDir, "smart-upload/work/a"))) {
            assertThrows(IllegalArgumentException::class.java) { FileProvider.getUriForFile(app, authority, file) }
        }
    }

    @Test fun malformedOrPartlyUngrantedBatchesNeverSilentlyDropAPage() {
        open()
        grants.remove(images.last())
        pickBoth()
        assertTrue(editor.state.pages.isEmpty())
        assertEquals(UploadProblem.Unreadable, editor.state.problem)
        editor.photos()
        chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("file:///ignored.jpg")))
        worker.drain()
        assertTrue(editor.state.pages.isEmpty())
        assertTrue(replies.isEmpty())
        editor.cancel()
        assertEquals(listOf(null), replies)
    }

    @Test fun onlyTheCurrentOwnerCanFinishAndLatePickerResultsCannotReachANewRequest() {
        open()
        val stale = editor
        stale.photos()
        chooser.cancel()
        assertTrue(chooser.pickerBusy)
        chooser.deliver(Activity.RESULT_OK, Intent().setData(images.first()))
        assertFalse(chooser.pickerBusy)
        open()
        stale.cancel()
        stale.useFile()
        assertNotNull(assistant.current)
        pickBoth()
        editor.select(UploadLimit.Small)
        editor.prepare()
        epoch++
        worker.drain()
        assertNull(assistant.current)
        assertEquals(listOf(null, null), replies)
        assertFalse(chooser.pickerBusy)
        assertFalse(File(app.cacheDir, "smart-upload").walkTopDown().any { it.isFile })
    }

    @Test fun aSecondPromptAndAnInvalidatedDraftCannotStealOrFinishTheOriginalRequest() {
        open()
        val first = editor
        open()
        assertEquals(listOf(null), replies)
        assertTrue(assistant.current === first)
        pickBoth()
        editor.select(UploadLimit.Medium)
        editor.prepare()
        worker.drain()
        checkNotNull(editor.state.draft).file.writeBytes(byteArrayOf())
        editor.attach()
        worker.drain()
        assertEquals(UploadProblem.Processing, editor.state.problem)
        assertNull(editor.state.draft)
        assertEquals(2, editor.state.pages.size)
        assertEquals(listOf(null), replies)
        editor.prepare()
        worker.drain()
        assertNotNull(editor.state.draft)
        editor.attach()
        chooser.cancel()
        worker.drain()
        assertEquals(listOf(null, null), replies)
        assertFalse(File(app.cacheDir, "smart-upload").walkTopDown().any { it.isFile })
    }

    @Test fun neitherOriginalNorPhotoPickerMayReflectAnAssistantPrivateUri() {
        val internal = Uri.parse("content://${app.packageName}.smartupload/pdf/old/document.pdf")
        grants += internal
        open()
        editor.photos()
        chooser.deliver(Activity.RESULT_OK, Intent().setData(internal))
        worker.drain()
        assertEquals(UploadProblem.Unreadable, editor.state.problem)
        editor.useFile()
        chooser.deliver(Activity.RESULT_OK, Intent().setData(internal))
        worker.drain()
        assertEquals(listOf(null), replies)
    }

    @Test fun aTimedOutOperationCanNeverCompleteAgainEvenIfItsProviderEventuallyReturns() {
        val results = mutableListOf<Result<Int>>()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val operation = UploadOperation(worker, {
            entered.countDown()
            check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
            42
        }) { results += it }
        operation.start()
        val running = worker.start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(46))
            assertEquals(UploadProblem.Timeout, (results.single().exceptionOrNull() as UploadFailure).problem)
            assertFalse(running.isDone)
        } finally {
            release.countDown()
            running.get(5, java.util.concurrent.TimeUnit.SECONDS)
            worker.drain()
        }
        assertEquals(1, results.size)
    }

    @Test fun syntheticMemoryPressureSettlesAsFailureAndReleasesTheWorkerSlot() {
        val results = mutableListOf<Result<Int>>()
        repeat(3) {
            UploadOperation<Int>(worker, { throw OutOfMemoryError("synthetic") }) { results += it }.start()
            worker.drain()
        }
        assertEquals(3, results.size)
        assertTrue(results.all { it.exceptionOrNull() is OutOfMemoryError })
        UploadOperation(worker, { 1 }) { results += it }.start()
        worker.drain()
        assertEquals(1, results.last().getOrThrow())
    }

    private fun pickBoth() {
        editor.photos()
        val intent = launched.last()
        assertEquals("image/*", intent.type)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        chooser.deliver(Activity.RESULT_OK, Intent().apply {
            clipData = ClipData.newRawUri("", images.first()).apply { addItem(ClipData.Item(images.last())) }
        })
        worker.drain()
    }

    private fun open(type: String = "application/pdf", multiple: Boolean = false) {
        chooser.open(view, { replies.add(it?.toList()) }, object : FileChooserParams() {
            override fun getMode() = if (multiple) MODE_OPEN_MULTIPLE else MODE_OPEN
            override fun getAcceptTypes() = arrayOf(type)
            override fun isCaptureEnabled() = false
            override fun getTitle(): CharSequence? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT)
        })
    }
}
