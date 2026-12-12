package dev.junta.firmamobile.browser.upload

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import dev.junta.firmamobile.browser.UploadPermissionGate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SmartUploadReviewTest {
    private val app = RuntimeEnvironment.getApplication()
    private val io = UploadPermissionGate()
    private val assistant = SmartUploadAssistant(app, io) { it.authority == "gallery.example" }
    private val editor get() = checkNotNull(assistant.current)
    private val tools get() = editor.review
    private val replies = mutableListOf<Uri?>()

    @Before fun begin() {
        PDFBoxResourceLoader.init(app)
        assistant.begin(UploadOwner({ true }, { true }, { error("unexpected file picker") }, { replies += it }))
        val a = image("a", 720, 960, Color.GREEN)
        val b = image("b", 640, 480, Color.BLUE)
        editor.photos()
        editor.deliver(Activity.RESULT_OK, Intent().apply {
            clipData = ClipData.newRawUri("", a).apply { addItem(ClipData.Item(b)) }
        })
        io.drain()
        assertEquals(2, editor.state.pages.size)
        editor.select(UploadLimit.Small)
    }

    @After fun finish() {
        assistant.clear()
        io.drain()
    }

    @Test fun editingAndReorderingInvalidateTheOldDraftAndThePdfMatchesThePreview() {
        editor.prepare()
        io.drain()
        val old = checkNotNull(editor.state.draft)
        val original = editor.state.pages.first()
        val bytes = original.jpeg.readBytes()
        tools.open(original)
        io.drain()
        editor.attach()
        assertTrue(replies.isEmpty())
        tools.trim(PageEdge.Left, 10)
        tools.trim(PageEdge.Top, 5)
        tools.turn()
        tools.toggleContrast()
        tools.move(1)
        val staged = checkNotNull(tools.current)
        assertEquals(1, staged.position)
        assertEquals(10, staged.edits.margins.top)
        assertEquals(5, staged.edits.margins.right)
        assertSame(original, editor.state.pages.first())
        tools.apply()
        io.drain()
        assertNull(tools.current)
        assertNull(editor.state.draft)
        assertFalse(old.file.exists())
        assertEquals(original.jpeg, editor.state.pages.last().jpeg)
        assertTrue(bytes.contentEquals(original.jpeg.readBytes()))
        editor.prepare()
        io.drain()
        val result = checkNotNull(editor.state.draft)
        assertTrue(UploadLimit.Small.fits(result.bytes))
        PDDocument.load(result.file).use { pdf ->
            assertEquals(2, pdf.numberOfPages)
            val pages = pdf.pages.map { page ->
                val res = page.resources
                res.getXObject(res.xObjectNames.single()) as PDImageXObject
            }
            assertEquals(listOf(640, 912), pages.map { it.width })
            assertEquals(listOf(480, 648), pages.map { it.height })
            assertTrue(Color.blue(pages.first().image.getPixel(200, 200)) > 220)
            val preview = editor.state.pages.last().preview
            val actual = pages.last().image
            for (image in listOf(preview, actual)) {
                val left = image.getPixel(image.width / 5, image.height / 2)
                val right = image.getPixel(4 * image.width / 5, image.height / 2)
                assertTrue(abs(Color.red(left) - Color.green(left)) <= 2)
                assertTrue(Color.green(left) > 160)
                assertTrue(Color.red(right) < 35)
            }
        }
        assertTrue(replies.isEmpty())
    }

    @Test fun undoStartsFromTheSameMetadataFreePhotoAndCancellingNeverChangesTheDraft() {
        val original = editor.state.pages.first()
        editor.prepare()
        io.drain()
        val firstDraft = checkNotNull(editor.state.draft)
        tools.open(original)
        io.drain()
        tools.turn()
        tools.trim(PageEdge.Bottom, 15)
        tools.close()
        assertSame(firstDraft, editor.state.draft)
        assertSame(original, editor.state.pages.first())
        tools.open(original)
        io.drain()
        tools.toggleContrast()
        tools.apply()
        tools.open(editor.state.pages.first())
        io.drain()
        tools.reset()
        tools.apply()
        val restored = editor.state.pages.first()
        assertEquals(PhotoEdits(), restored.edits)
        assertEquals(original.jpeg, restored.jpeg)
        val sample = restored.preview.getPixel(restored.preview.width / 2, 3 * restored.preview.height / 4)
        assertTrue(Color.green(sample) > 210 && Color.red(sample) < 45)
    }

    @Test fun rejectOvercroppingBeforeTheUserCanLoseAnEdgeAndRejectStaleEdits() {
        val small = editor.state.pages.last()
        tools.open(small)
        io.drain()
        PageEdge.entries.forEach { tools.trim(it, 25) }
        assertFalse(checkNotNull(tools.current).readable)
        tools.apply()
        assertNotNull(tools.current)
        assertSame(small, editor.state.pages.last())
        tools.reset()
        assertTrue(checkNotNull(tools.current).readable)
        val old = editor
        old.cancel()
        old.review.apply()
        old.review.turn()
        assertNull(old.review.current)
        assertNull(assistant.current)
        assertEquals(listOf(null), replies)
    }

    @Test fun fourTurnsPreserveAllEdgesAcrossSeededPageShapes() {
        val random = Random(570802)
        repeat(2048) {
            val width = random.nextInt(480, 2201)
            val height = random.nextInt(480, 2201)
            val margins = PageMargins(random.nextInt(26), random.nextInt(26), random.nextInt(26), random.nextInt(26))
            val original = PhotoEdits(margins = margins)
            var edit = original
            repeat(4) {
                val area = edit.bounds(width, height)
                assertTrue(area.width() > 0 && area.height() > 0)
                edit = edit.turned()
                val next = edit.bounds(width, height)
                assertEquals(area.width(), next.height())
                assertEquals(area.height(), next.width())
            }
            assertEquals(original, edit)
        }
    }

    private fun image(key: String, width: Int, height: Int, color: Int): Uri {
        val data = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(color)
            drawRect(0f, 0f, width.toFloat(), height / 3f, Paint().apply { this.color = Color.BLACK })
        }
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, data)
        bitmap.recycle()
        val uri = Uri.parse("content://gallery.example/$key")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(data.toByteArray()))
        return uri
    }
}
