package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePadesGeometryPropertyTest {
    @Test
    fun seededRectValidityInsideAndIntersectsInvariants() {
        val random = Random(13036)
        repeat(240) {
            val l1 = random.nextInt(0, 400).toFloat()
            val b1 = random.nextInt(0, 400).toFloat()
            val w1 = random.nextInt(1, 200).toFloat()
            val h1 = random.nextInt(1, 200).toFloat()
            val r1 = NativePadesRect(l1, b1, l1 + w1, b1 + h1)

            val l2 = random.nextInt(0, 400).toFloat()
            val b2 = random.nextInt(0, 400).toFloat()
            val w2 = random.nextInt(1, 200).toFloat()
            val h2 = random.nextInt(1, 200).toFloat()
            val r2 = NativePadesRect(l2, b2, l2 + w2, b2 + h2)

            assertTrue(r1.valid())
            assertTrue(r1.inside(r1))
            assertTrue(r1.intersects(r1))
            assertEquals(r1.intersects(r2), r2.intersects(r1))
            assertEquals(r1, NativePadesRect.from(r1.pdf()))

            val touchingRight = NativePadesRect(r1.right, r1.bottom, r1.right + 10f, r1.top)
            val touchingTop = NativePadesRect(r1.left, r1.top, r1.right, r1.top + 10f)
            assertFalse(r1.intersects(touchingRight))
            assertFalse(r1.intersects(touchingTop))

            val enclosing = NativePadesRect(r1.left - 1f, r1.bottom - 1f, r1.right + 1f, r1.top + 1f)
            assertTrue(r1.inside(enclosing))
            assertFalse(enclosing.inside(r1))
        }
    }

    @Test
    fun rectRejectsNonFiniteZeroInvertedAndOverflowBounds() {
        val invalid = listOf(
            NativePadesRect(0f, 0f, 0f, 10f),
            NativePadesRect(0f, 0f, 10f, 0f),
            NativePadesRect(10f, 0f, 5f, 10f),
            NativePadesRect(0f, 10f, 10f, 5f),
            NativePadesRect(Float.NaN, 0f, 10f, 10f),
            NativePadesRect(0f, Float.POSITIVE_INFINITY, 10f, 10f),
            NativePadesRect(-Float.MAX_VALUE, 0f, Float.MAX_VALUE, 10f),
            NativePadesRect(0f, -Float.MAX_VALUE, 10f, Float.MAX_VALUE),
        )
        for (rect in invalid) {
            assertFalse("Expected invalid rect: $rect", rect.valid())
        }
    }

    @Test
    fun matrixPreservesOrientationAndMapsDisplayBoxCorners() {
        val random = Random(13036 + 1)
        val rotations = listOf(0, 90, 180, 270)
        repeat(80) { index ->
            val rotation = rotations[index % rotations.size]
            val rect = NativePadesRect(10f, 20f, 10f + random.nextInt(100, 300), 20f + random.nextInt(30, 120))
            val geometry = NativePadesGeometry(pageIndex = 0, rotation = rotation, rect = rect)
            val dw = geometry.displayWidth
            val dh = geometry.displayHeight
            val m = geometry.matrix(dw, dh)
            assertEquals(6, m.size)
            val determinant = m[0] * m[3] - m[1] * m[2]
            assertEquals(1f, determinant, 1e-5f)

            val corners = listOf(0f to 0f, dw to 0f, 0f to dh, dw to dh)
            val mapped = corners.map { (x, y) -> (m[0] * x + m[2] * y + m[4]) to (m[1] * x + m[3] * y + m[5]) }
            assertEquals(0f, mapped.minOf { it.first }, 1e-4f)
            assertEquals(rect.width, mapped.maxOf { it.first }, 1e-4f)
            assertEquals(0f, mapped.minOf { it.second }, 1e-4f)
            assertEquals(rect.height, mapped.maxOf { it.second }, 1e-4f)
        }
    }

    @Test
    fun seededResolvePreservesDimensionsAndInvertsAllRotations() {
        val random = Random(13036 + 2)
        val rotations = listOf(0, 90, 180, 270)
        repeat(200) { index ->
            val rotation = rotations[index % rotations.size]
            val originX = random.nextInt(0, 40).toFloat()
            val originY = random.nextInt(0, 40).toFloat()
            val mediaW = random.nextInt(520, 800).toFloat()
            val mediaH = random.nextInt(520, 800).toFloat()
            val media = PDRectangle(originX, originY, mediaW, mediaH)
            val page = pageWithBox(media, rotation)

            val sideways = rotation == 90 || rotation == 270
            val rotOriginX = if (sideways) originY.toInt() else originX.toInt()
            val rotOriginY = if (sideways) originX.toInt() else originY.toInt()
            val rotW = if (sideways) mediaH.toInt() else mediaW.toInt()
            val rotH = if (sideways) mediaW.toInt() else mediaH.toInt()

            val h = random.nextInt(24, 80)
            val w = random.nextInt(maxOf(100, h * 2), minOf(480, h * 8) + 1)
            val llx = rotOriginX + random.nextInt(0, rotW - w + 1)
            val lly = rotOriginY + random.nextInt(0, rotH - h + 1)
            val placement = NativePadesVisiblePlacement(1, llx, lly, llx + w, lly + h)

            val resolved = NativePadesGeometry.resolve(page, index % 5, placement)
            assertEquals(index % 5, resolved.pageIndex)
            assertEquals(rotation, resolved.rotation)
            assertTrue(resolved.rect.valid())
            assertTrue(resolved.rect.inside(NativePadesRect.from(media)))
            assertEquals(w.toFloat(), resolved.displayWidth, 1e-4f)
            assertEquals(h.toFloat(), resolved.displayHeight, 1e-4f)

            val relL = resolved.rect.left - originX
            val relB = resolved.rect.bottom - originY
            val relR = resolved.rect.right - originX
            val relT = resolved.rect.top - originY
            val expected = when (rotation) {
                90 -> listOf(relB, mediaW - relR, relT, mediaW - relL)
                180 -> listOf(mediaW - relR, mediaH - relT, mediaW - relL, mediaH - relB)
                270 -> listOf(mediaH - relT, relL, mediaH - relB, relR)
                else -> listOf(relL, relB, relR, relT)
            }
            assertEquals(placement.lowerLeftX.toFloat(), expected[0] + rotOriginX, 1e-4f)
            assertEquals(placement.lowerLeftY.toFloat(), expected[1] + rotOriginY, 1e-4f)
            assertEquals(placement.upperRightX.toFloat(), expected[2] + rotOriginX, 1e-4f)
            assertEquals(placement.upperRightY.toFloat(), expected[3] + rotOriginY, 1e-4f)
        }
    }

    @Test
    fun resolveRejectsPlacementOutsideMediaOrTighterCropBox() {
        val media = PDRectangle(0f, 0f, 600f, 800f)
        val crop = PDRectangle(50f, 50f, 500f, 700f)
        val page = pageWithBox(media, rotation = 0, crop = crop)

        val insideCrop = NativePadesVisiblePlacement(1, 60, 60, 260, 120)
        assertEquals(NativePadesRect(60f, 60f, 260f, 120f), NativePadesGeometry.resolve(page, 0, insideCrop).rect)

        val outsideCrop = NativePadesVisiblePlacement(1, 10, 60, 210, 120)
        assertIllegalArgument("outside CropBox") { NativePadesGeometry.resolve(page, 0, outsideCrop) }

        val outsideMedia = NativePadesVisiblePlacement(1, 450, 60, 650, 120)
        assertIllegalArgument("outside MediaBox") { NativePadesGeometry.resolve(page, 0, outsideMedia) }
    }

    @Test
    fun resolveRejectsInvalidUserUnitRotationAndRawBoxes() {
        val placement = NativePadesVisiblePlacement(1, 20, 20, 220, 80)

        val unitOne = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            cosObject.setItem(COSName.getPDFName("UserUnit"), COSFloat(1f))
        }
        assertEquals(0, NativePadesGeometry.resolve(unitOne, 0, placement).rotation)

        val badUserUnit = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            cosObject.setItem(COSName.getPDFName("UserUnit"), COSFloat(2f))
        }
        assertIllegalArgument("UserUnit != 1") { NativePadesGeometry.resolve(badUserUnit, 0, placement) }

        val badRotation = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            cosObject.setItem(COSName.ROTATE, COSInteger.get(45L))
        }
        assertIllegalArgument("non-right-angle Rotate") { NativePadesGeometry.resolve(badRotation, 0, placement) }

        val floatRotation = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            cosObject.setItem(COSName.ROTATE, COSFloat(90f))
        }
        assertIllegalArgument("non-integer Rotate") { NativePadesGeometry.resolve(floatRotation, 0, placement) }

        val negativeMedia = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            val raw = COSArray().apply {
                add(COSFloat(-10f))
                add(COSFloat(0f))
                add(COSFloat(600f))
                add(COSFloat(800f))
            }
            cosObject.setItem(COSName.MEDIA_BOX, raw)
        }
        assertIllegalArgument("negative MediaBox origin") { NativePadesGeometry.resolve(negativeMedia, 0, placement) }

        val shortCrop = pageWithBox(PDRectangle(0f, 0f, 600f, 800f), rotation = 0).apply {
            val raw = COSArray().apply {
                add(COSFloat(0f))
                add(COSFloat(0f))
                add(COSFloat(600f))
            }
            cosObject.setItem(COSName.CROP_BOX, raw)
        }
        assertIllegalArgument("short CropBox array") { NativePadesGeometry.resolve(shortCrop, 0, placement) }
    }

    private fun assertIllegalArgument(label: String, block: () -> Unit) {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("Expected IllegalArgumentException for $label, got $error", error is IllegalArgumentException)
    }

    private fun pageWithBox(media: PDRectangle, rotation: Int, crop: PDRectangle? = null): PDPage =
        PDPage(media).apply {
            this.rotation = rotation
            if (crop != null) this.cropBox = crop
        }
}
