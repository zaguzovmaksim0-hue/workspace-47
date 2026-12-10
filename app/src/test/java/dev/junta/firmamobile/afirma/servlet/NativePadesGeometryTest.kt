package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlin.math.min
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePadesGeometryTest {

    @Test
    fun nativePadesRectValidInsideIntersectsAndPdfBoundaries() {
        val box = NativePadesRect(10f, 20f, 210f, 120f)
        assertTrue(box.valid())
        assertEquals(200f, box.width, 1e-4f)
        assertEquals(100f, box.height, 1e-4f)
        assertEquals(box, NativePadesRect.from(box.pdf()))

        val invalidRects = listOf(
            NativePadesRect(10f, 20f, 10f, 50f),
            NativePadesRect(10f, 20f, 5f, 50f),
            NativePadesRect(10f, 20f, 50f, 20f),
            NativePadesRect(Float.NaN, 0f, 10f, 10f),
            NativePadesRect(0f, 0f, Float.POSITIVE_INFINITY, 10f),
            NativePadesRect(-Float.MAX_VALUE, 0f, Float.MAX_VALUE, 10f),
        )
        for (rect in invalidRects) {
            assertFalse("Expected invalid rect: $rect", rect.valid())
        }

        val inner = NativePadesRect(10f, 20f, 100f, 80f)
        assertTrue(inner.inside(box))
        assertFalse(NativePadesRect(9.99f, 20f, 100f, 80f).inside(box))
        assertFalse(NativePadesRect(10f, 20f, 210.01f, 80f).inside(box))

        val touchingRight = NativePadesRect(210f, 20f, 300f, 120f)
        val overlapping = NativePadesRect(209f, 119f, 300f, 200f)
        assertFalse(box.intersects(touchingRight))
        assertFalse(touchingRight.intersects(box))
        assertTrue(box.intersects(overlapping))
        assertTrue(overlapping.intersects(box))
    }

    @Test
    fun matrixProducesExpectedAffineTransformsForAllQuarterRotations() {
        val w = 200f
        val h = 60f
        val dummyRect = NativePadesRect(0f, 0f, w, h)
        val expected = mapOf(
            0 to listOf(1f, 0f, 0f, 1f, 0f, 0f),
            90 to listOf(0f, 1f, -1f, 0f, h, 0f),
            180 to listOf(-1f, 0f, 0f, -1f, w, h),
            270 to listOf(0f, -1f, 1f, 0f, 0f, w),
            45 to listOf(1f, 0f, 0f, 1f, 0f, 0f),
        )
        for ((rotation, want) in expected) {
            val geo = NativePadesGeometry(0, rotation, dummyRect)
            val actual = geo.matrix(w, h)
            assertEquals("Rotation $rotation matrix mismatch", want, actual)
            val determinant = actual[0] * actual[3] - actual[1] * actual[2]
            assertEquals(1f, determinant, 1e-5f)
        }
    }

    @Test
    fun resolveHandlesAllFourRotationsAndNonZeroMediaBoxOrigin() {
        val media = PDRectangle(20f, 30f, 600f, 400f)
        val mediaRect = NativePadesRect.from(media)
        val expectedByRotation = mapOf(
            0 to NativePadesRect(30f, 45f, 230f, 95f),
            90 to NativePadesRect(555f, 40f, 605f, 240f),
            180 to NativePadesRect(410f, 365f, 610f, 415f),
            270 to NativePadesRect(35f, 220f, 85f, 420f),
        )
        for ((rotation, expectedRect) in expectedByRotation) {
            val page = PDPage(media).apply { this.rotation = rotation }
            val sideways = rotation == 90 || rotation == 270
            val originX = if (sideways) 30 else 20
            val originY = if (sideways) 20 else 30
            val placement = NativePadesVisiblePlacement(
                page = 1,
                lowerLeftX = originX + 10,
                lowerLeftY = originY + 15,
                upperRightX = originX + 210,
                upperRightY = originY + 65,
            )
            val resolved = NativePadesGeometry.resolve(page, 2, placement)
            assertEquals(2, resolved.pageIndex)
            assertEquals(rotation, resolved.rotation)
            assertEquals("Rotation $rotation rect mismatch", expectedRect, resolved.rect)
            assertTrue(resolved.rect.valid())
            assertTrue(resolved.rect.inside(mediaRect))
            assertEquals(200f, resolved.displayWidth, 1e-4f)
            assertEquals(50f, resolved.displayHeight, 1e-4f)
        }
    }

    @Test
    fun resolveRejectsPlacementOutsideMediaBoxOrClippedCropBox() {
        val page = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cropBox = PDRectangle(50f, 50f, 300f, 200f)
        }
        val insideCrop = NativePadesVisiblePlacement(1, 60, 60, 260, 110)
        assertTrue(NativePadesGeometry.resolve(page, 0, insideCrop).rect.valid())

        val outsideCrop = NativePadesVisiblePlacement(1, 10, 60, 210, 110)
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(page, 0, outsideCrop)
        }

        val outsideMedia = NativePadesVisiblePlacement(1, 250, 60, 450, 110)
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(page, 0, outsideMedia)
        }
    }

    @Test
    fun validateRawGeometryRejectsMalformedUserUnitRotationAndBoxes() {
        val validPlacement = NativePadesVisiblePlacement(1, 10, 10, 210, 60)

        val unitOne = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cosObject.setFloat(COSName.getPDFName("UserUnit"), 1f)
        }
        assertTrue(NativePadesGeometry.resolve(unitOne, 0, validPlacement).rect.valid())

        val badUnit = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cosObject.setFloat(COSName.getPDFName("UserUnit"), 2f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(badUnit, 0, validPlacement)
        }

        val nonNumericUnit = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cosObject.setItem(COSName.getPDFName("UserUnit"), COSName.getPDFName("PDF"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(nonNumericUnit, 0, validPlacement)
        }

        val badRotate = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cosObject.setInt(COSName.ROTATE, 45)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(badRotate, 0, validPlacement)
        }

        val shortMediaBox = PDPage(PDRectangle(0f, 0f, 400f, 300f)).apply {
            cosObject.setItem(COSName.MEDIA_BOX, COSArray().apply {
                add(COSFloat(0f)); add(COSFloat(0f)); add(COSFloat(400f))
            })
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(shortMediaBox, 0, validPlacement)
        }

        val negativeOrigin = PDPage(PDRectangle(-10f, 0f, 400f, 300f))
        assertThrows(IllegalArgumentException::class.java) {
            NativePadesGeometry.resolve(negativeOrigin, 0, validPlacement)
        }
    }

    @Test
    fun seededPropertyResolvePreservesAreaBoundsAndDisplayDimensions() {
        val rng = Random(13037)
        val rotations = listOf(0, 90, 180, 270)
        repeat(200) {
            val ox = rng.nextInt(0, 80)
            val oy = rng.nextInt(0, 80)
            val pw = rng.nextInt(520, 1200)
            val ph = rng.nextInt(520, 1200)
            val rotation = rotations[rng.nextInt(rotations.size)]
            val media = PDRectangle(ox.toFloat(), oy.toFloat(), pw.toFloat(), ph.toFloat())
            val page = PDPage(media).apply { this.rotation = rotation }

            val sideways = rotation == 90 || rotation == 270
            val dispOriginX = if (sideways) oy else ox
            val dispOriginY = if (sideways) ox else oy
            val dispW = if (sideways) ph else pw
            val dispH = if (sideways) pw else ph

            val height = rng.nextInt(24, 100)
            val minWidth = maxOf(100, height * 2)
            val maxWidth = min(480, height * 8)
            val width = rng.nextInt(minWidth, maxWidth + 1)
            val llx = dispOriginX + rng.nextInt(0, dispW - width + 1)
            val lly = dispOriginY + rng.nextInt(0, dispH - height + 1)

            val placement = NativePadesVisiblePlacement(1, llx, lly, llx + width, lly + height)
            val geometry = NativePadesGeometry.resolve(page, 0, placement)

            assertTrue(geometry.rect.valid())
            assertTrue(geometry.rect.inside(NativePadesRect.from(media)))
            assertEquals(width.toFloat(), geometry.displayWidth, 1e-3f)
            assertEquals(height.toFloat(), geometry.displayHeight, 1e-3f)
            assertEquals((width * height).toFloat(), geometry.rect.width * geometry.rect.height, 1e-2f)
            val matrix = geometry.matrix(geometry.displayWidth, geometry.displayHeight)
            assertEquals(1f, matrix[0] * matrix[3] - matrix[1] * matrix[2], 1e-5f)
        }
    }

    @Test
    fun seededPropertyRectInsideTransitivityAndIntersectsSymmetry() {
        val rng = Random(13037)
        repeat(200) {
            val a = randomRect(rng)
            val b = randomRect(rng)
            if (a.valid() && b.valid()) {
                assertEquals(a.intersects(b), b.intersects(a))
                assertTrue(a.intersects(a))
            }
            val outerLeft = rng.nextInt(0, 50).toFloat()
            val outerBottom = rng.nextInt(0, 50).toFloat()
            val midLeft = outerLeft + rng.nextInt(0, 20).toFloat()
            val midBottom = outerBottom + rng.nextInt(0, 20).toFloat()
            val innerLeft = midLeft + rng.nextInt(0, 20).toFloat()
            val innerBottom = midBottom + rng.nextInt(0, 20).toFloat()
            val innerRight = innerLeft + rng.nextInt(1, 30).toFloat()
            val innerTop = innerBottom + rng.nextInt(1, 30).toFloat()
            val midRight = innerRight + rng.nextInt(0, 20).toFloat()
            val midTop = innerTop + rng.nextInt(0, 20).toFloat()
            val outerRight = midRight + rng.nextInt(0, 20).toFloat()
            val outerTop = midTop + rng.nextInt(0, 20).toFloat()

            val inner = NativePadesRect(innerLeft, innerBottom, innerRight, innerTop)
            val mid = NativePadesRect(midLeft, midBottom, midRight, midTop)
            val outer = NativePadesRect(outerLeft, outerBottom, outerRight, outerTop)
            assertTrue(inner.valid() && mid.valid() && outer.valid())
            assertTrue(inner.inside(mid))
            assertTrue(mid.inside(outer))
            assertTrue(inner.inside(outer))
            assertTrue(inner.intersects(outer))
        }
    }

    private fun randomRect(rng: Random): NativePadesRect {
        val left = rng.nextInt(0, 100).toFloat()
        val bottom = rng.nextInt(0, 100).toFloat()
        val right = left + rng.nextInt(-5, 80).toFloat()
        val top = bottom + rng.nextInt(-5, 80).toFloat()
        return NativePadesRect(left, bottom, right, top)
    }
}
