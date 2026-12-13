package dev.junta.firmamobile.ui.documents

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.junta.firmamobile.afirma.servlet.NativePadesGeometry
import dev.junta.firmamobile.ui.SessionPage
import dev.junta.firmamobile.ui.stamp.NativePlacementResult
import dev.junta.firmamobile.ui.stamp.PdfStampPreviewInfo
import dev.junta.firmamobile.ui.stamp.occupiedCells
import dev.junta.firmamobile.ui.stamp.stampPage
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class V15DocumentsStampTest {
    @Test
    fun suggestionRespectsEditorMarginAndAvoidsOccupiedTilesAtEveryRotation() {
        for (angle in listOf(0, 90, 180, 270)) {
            PDDocument().use { document ->
                val page = PDPage().apply { rotation = angle }
                document.addPage(page)
                val pdf = ByteArrayOutputStream().use { output -> document.save(output); output.toByteArray() }
                val (width, height) = if (angle % 180 == 0) 612 to 792 else 792 to 612
                val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val snapshot = SessionPage(image, 1)
                val header = PdfStampPreviewInfo("Example", "", "")
                try {
                    image.eraseColor(Color.WHITE)
                    image.setPixel(width - 42, height - 42, Color.BLACK)
                    val check = stampPage(pdf, pdf.documentDigest(), 0, snapshot, header)
                    val position = checkNotNull(check.suggestion).toNativePadesVisiblePlacement()
                    require(position is NativePlacementResult.Valid)
                    val area = NativePadesGeometry.resolve(page, 0, position.placement).rect
                    val media = dev.junta.firmamobile.afirma.servlet.NativePadesRect.from(page.mediaBox)
                    assertFalse(occupiedCells(image, media, angle).any { it.intersects(area) })
                    image.eraseColor(Color.BLACK)
                    assertNull(stampPage(pdf, pdf.documentDigest(), 0, snapshot, header).suggestion)
                } finally {
                    image.recycle()
                }
            }
        }
    }
}
