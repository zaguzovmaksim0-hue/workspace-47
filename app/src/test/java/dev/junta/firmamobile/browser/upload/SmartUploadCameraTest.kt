package dev.junta.firmamobile.browser.upload

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.browser.BrowserFileChooser
import dev.junta.firmamobile.browser.UploadPermissionGate
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = SmartUploadCameraTest.CameraApp::class, sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SmartUploadCameraTest {
    class CameraApp : Application() {
        val revoked = mutableListOf<Uri>()
        var rejectRevocation = false
        override fun revokeUriPermission(uri: Uri, modeFlags: Int) {
            assertEquals(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, modeFlags)
            revoked += uri
            if (rejectRevocation) throw SecurityException("synthetic")
        }
    }

    private val app = RuntimeEnvironment.getApplication() as CameraApp
    private val view = WebView(app)
    private val worker = UploadPermissionGate()
    private val launches = mutableListOf<Intent>()
    private val replies = mutableListOf<List<Uri>?>()
    private val assistant = SmartUploadAssistant(app, worker) { error("not a gallery result") }
    private val editor get() = checkNotNull(assistant.current)
    private var available = true
    private var epoch = 1L
    private val chooser = BrowserFileChooser({ epoch }, { it === view }, { false }, {
        launches += it
        if (!available) throw ActivityNotFoundException()
    }, worker).apply { smartUpload = assistant }

    @Before fun begin() {
        PDFBoxResourceLoader.init(app)
        val info = app.packageManager.resolveContentProvider("${app.packageName}.smartupload", PackageManager.GET_META_DATA)
        Robolectric.buildContentProvider(SmartUploadFileProvider::class.java).create(checkNotNull(info))
        chooser.open(view, { replies.add(it?.toList()) }, object : FileChooserParams() {
            override fun getMode() = MODE_OPEN
            override fun getAcceptTypes() = arrayOf("application/pdf")
            override fun isCaptureEnabled() = false
            override fun getTitle(): CharSequence? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT)
        })
    }

    @After fun finish() {
        chooser.close()
        worker.drain()
        assertFalse(File(app.cacheDir, "smart-upload").walkTopDown().any { it.isFile })
        view.destroy()
    }

    @Test fun explicitCameraShotsIgnoreReturnedDataAndOnlyExposeOneConfirmedReadOnlyPdf() {
        assertTrue(launches.isEmpty())
        val a = take()
        writePhoto(a, Color.RED, ExifInterface.ORIENTATION_ROTATE_90)
        deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://unrelated.example/not-the-photo")))
        assertEquals(listOf(a), app.revoked)
        assertTrue(editor.state.pages.first().preview.height > editor.state.pages.first().preview.width)
        val b = take()
        assertNotEquals(a, b)
        writePhoto(b, Color.GREEN)
        deliver(Activity.RESULT_OK, null)
        assertEquals(listOf(a, b), app.revoked)
        assertEquals(2, editor.state.pages.size)
        assertTrue(replies.isEmpty())
        editor.select(UploadLimit.Small)
        editor.prepare()
        worker.drain()
        editor.attach()
        worker.drain()
        val pdf = checkNotNull(replies.single()).single()
        assertEquals("pdf", pdf.pathSegments.first())
        val data = checkNotNull(app.contentResolver.openInputStream(pdf)).use { it.readBytes() }
        PDDocument.load(data).use { assertEquals(2, it.numberOfPages) }
        assertThrows(SecurityException::class.java) { app.contentResolver.openOutputStream(pdf, "w") }
    }

    @Test fun aCancelledOrEmptyRetakePreservesTheOldPageAndNeverUsesTheThumbnail() {
        val a = take()
        writePhoto(a, Color.RED)
        deliver(Activity.RESULT_OK, null)
        val original = editor.state.pages.single()
        val b = take(original)
        writePhoto(b, Color.GREEN)
        deliver(Activity.RESULT_CANCELED, null)
        assertSame(original, editor.state.pages.single())
        val c = take(original)
        deliver(Activity.RESULT_OK, Intent().putExtra("data", original.preview))
        assertEquals(UploadProblem.CameraEmpty, editor.state.problem)
        assertSame(original, editor.state.pages.single())
        val d = take(original)
        writePhoto(d, Color.BLUE)
        deliver(Activity.RESULT_OK, null)
        assertNotEquals(original, editor.state.pages.single())
        assertFalse(original.jpeg.exists())
        assertEquals(listOf(a, b, c, d), app.revoked)
        assertTrue(replies.isEmpty())
    }

    @Test fun unavailableCameraReleasesItsTargetAndStillAllowsTheOriginalPicker() {
        available = false
        val uri = take()
        assertEquals(UploadProblem.CameraUnavailable, editor.state.problem)
        assertFalse(editor.state.busy)
        assertEquals(listOf(uri), app.revoked)
        assertNoCaptures()
        available = true
        editor.useFile()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, launches.last().action)
        chooser.deliver(Activity.RESULT_CANCELED, null)
        assertEquals(listOf(null), replies)
    }

    @Test fun navigationRevokesTheOneOutputBeforeAnyLateResultCanBeRead() {
        val uri = take()
        writePhoto(uri, Color.BLUE)
        epoch++
        chooser.cancel()
        assertEquals(listOf(uri), app.revoked)
        worker.drain()
        assertNoCaptures()
        assertTrue(chooser.pickerBusy)
        deliver(Activity.RESULT_OK, Intent().setData(uri))
        assertFalse(chooser.pickerBusy)
        assertEquals(listOf(null), replies)
    }

    @Test fun losingTheOwnerWhileAllocatingCannotLaunchAnActivity() {
        editor.camera.take()
        epoch++
        worker.drain()
        assertTrue(launches.isEmpty())
        assertNoCaptures()
        assertEquals(listOf(null), replies)
    }

    @Test fun aFailedRevocationIsNeverTreatedAsATrustedSnapshot() {
        val uri = take()
        writePhoto(uri, Color.RED)
        app.rejectRevocation = true
        deliver(Activity.RESULT_OK, null)
        assertTrue(editor.state.pages.isEmpty())
        assertTrue(replies.isEmpty())
        assertEquals(UploadProblem.CameraUnavailable, editor.state.problem)
        assertEquals(listOf(uri), app.revoked)
    }

    private fun take(replace: UploadPhoto? = null): Uri {
        val count = launches.size
        editor.camera.take(replace)
        editor.camera.take(replace)
        worker.drain()
        assertEquals(count + 1, launches.size)
        val intent = launches.last()
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
        assertEquals(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, intent.flags)
        val output = checkNotNull(intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))
        assertEquals(1, intent.clipData?.itemCount)
        assertEquals(output, intent.clipData?.getItemAt(0)?.uri)
        assertEquals("${app.packageName}.smartupload", output.authority)
        assertEquals("capture", output.pathSegments.first())
        return output
    }

    private fun writePhoto(uri: Uri, color: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL) {
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        checkNotNull(app.contentResolver.openOutputStream(uri, "w")).use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 93, it))
        }
        bitmap.recycle()
        val raw = File(app.cacheDir, "smart-upload/capture").walkTopDown().single { it.isFile }
        ExifInterface(raw.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
    }

    private fun deliver(code: Int, data: Intent?) {
        chooser.deliver(code, data)
        chooser.deliver(code, data)
        worker.drain()
        assertNoCaptures()
    }

    private fun assertNoCaptures() {
        assertFalse(File(app.cacheDir, "smart-upload/capture").walkTopDown().any { it.isFile })
    }
}
