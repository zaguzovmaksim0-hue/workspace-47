package dev.junta.firmamobile.ui.stamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfStampCoordinateMapperTest {
    private val a4Page = PdfPageSize.A4 // 595 x 842 pt
    private val screenSize = ScreenPageSize(widthPx = 595f, heightPx = 842f)
    private val zeroMarginConstraints = PdfStampConstraints(marginPt = 0f)

    @Test
    fun screenToPdf_invertsYAxisFromTopLeftToBottomLeft() {
        // Place a 200x60 box near the top-left of the screen (yPx = 40..100).
        val topRect = ScreenStampRect(xPx = 50f, yPx = 40f, widthPx = 200f, heightPx = 60f)
        val topPdf = PdfStampCoordinateMapper.screenToPdf(topRect, screenSize, a4Page, zeroMarginConstraints)

        assertEquals(50f, topPdf.llx, EPSILON)
        assertEquals(250f, topPdf.urx, EPSILON)
        assertEquals(a4Page.heightPt - 40f, topPdf.ury, EPSILON)
        assertEquals(a4Page.heightPt - 100f, topPdf.lly, EPSILON)

        // Place the same box near the bottom of the screen (yPx = 742..802).
        val bottomRect = ScreenStampRect(xPx = 50f, yPx = 742f, widthPx = 200f, heightPx = 60f)
        val bottomPdf = PdfStampCoordinateMapper.screenToPdf(bottomRect, screenSize, a4Page, zeroMarginConstraints)

        assertEquals(40f, bottomPdf.lly, EPSILON)
        assertEquals(100f, bottomPdf.ury, EPSILON)
        assertTrue(topPdf.lly > bottomPdf.ury)
    }

    @Test
    fun screenToPdf_clampsAtAllFourPageEdgesWithMargins() {
        val margin = PdfStampConstraints.DEFAULT_MARGIN_PT // 18 pt
        val constraints = PdfStampConstraints(marginPt = margin)

        // Beyond left edge (negative X)
        val leftOverflow = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = -120f, yPx = 300f, widthPx = 180f, heightPx = 54f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(margin, leftOverflow.llx, EPSILON)
        assertEquals(margin + 180f, leftOverflow.urx, EPSILON)

        // Beyond right edge
        val rightOverflow = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 550f, yPx = 300f, widthPx = 180f, heightPx = 54f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(a4Page.widthPt - margin, rightOverflow.urx, EPSILON)
        assertEquals(a4Page.widthPt - margin - 180f, rightOverflow.llx, EPSILON)

        // Beyond top edge (negative Y in screen space -> above pageHeightPt in PDF space)
        val topOverflow = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 200f, yPx = -90f, widthPx = 180f, heightPx = 54f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(a4Page.heightPt - margin, topOverflow.ury, EPSILON)
        assertEquals(a4Page.heightPt - margin - 54f, topOverflow.lly, EPSILON)

        // Beyond bottom edge (yPx + heightPx > heightPx -> below 0 in PDF space)
        val bottomOverflow = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 200f, yPx = 830f, widthPx = 180f, heightPx = 54f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(margin, bottomOverflow.lly, EPSILON)
        assertEquals(margin + 54f, bottomOverflow.ury, EPSILON)
    }

    @Test
    fun screenToPdf_enforcesMinimumAndMaximumBoxDimensions() {
        val constraints = PdfStampConstraints.Default

        // Too small / zero / negative box
        val tinyPdf = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 100f, yPx = 200f, widthPx = 12f, heightPx = 5f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(constraints.minWidthPt, tinyPdf.widthPt, EPSILON)
        assertEquals(constraints.minHeightPt, tinyPdf.heightPt, EPSILON)

        val negativePdf = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 100f, yPx = 200f, widthPx = -40f, heightPx = -10f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(constraints.minWidthPt, negativePdf.widthPt, EPSILON)
        assertEquals(constraints.minHeightPt, negativePdf.heightPt, EPSILON)

        // Too large box
        val hugePdf = PdfStampCoordinateMapper.screenToPdf(
            ScreenStampRect(xPx = 0f, yPx = 0f, widthPx = 900f, heightPx = 500f),
            screenSize,
            a4Page,
            constraints,
        )
        assertEquals(constraints.maxWidthPt, hugePdf.widthPt, EPSILON)
        assertEquals(constraints.maxHeightPt, hugePdf.heightPt, EPSILON)
        assertTrue(hugePdf.llx >= constraints.marginPt)
        assertTrue(hugePdf.urx <= a4Page.widthPt - constraints.marginPt)
        assertTrue(hugePdf.lly >= constraints.marginPt)
        assertTrue(hugePdf.ury <= a4Page.heightPt - constraints.marginPt)
    }

    @Test
    fun roundTrip_screenToPdfAndBackPreservesCoordinates() {
        val scaledScreen = ScreenPageSize(widthPx = 1080f, heightPx = 1528f)
        val originalScreen = ScreenStampRect(xPx = 216f, yPx = 916.8f, widthPx = 324f, heightPx = 108f)

        val pdf = PdfStampCoordinateMapper.screenToPdf(originalScreen, scaledScreen, a4Page)
        val roundTripped = PdfStampCoordinateMapper.pdfToScreen(pdf, a4Page, scaledScreen)

        assertEquals(originalScreen.xPx, roundTripped.xPx, 0.01f)
        assertEquals(originalScreen.yPx, roundTripped.yPx, 0.01f)
        assertEquals(originalScreen.widthPx, roundTripped.widthPx, 0.01f)
        assertEquals(originalScreen.heightPx, roundTripped.heightPx, 0.01f)
    }

    @Test
    fun roundTrip_normalizedToPdfAndBackPreservesCoordinates() {
        val originalNormalized = NormalizedStampRect(left = 0.25f, top = 0.60f, width = 0.35f, height = 0.08f)
        val pdf = PdfStampCoordinateMapper.normalizedToPdf(originalNormalized, a4Page)
        val roundTripped = PdfStampCoordinateMapper.pdfToNormalized(pdf, a4Page)

        assertEquals(originalNormalized.left, roundTripped.left, EPSILON)
        assertEquals(originalNormalized.top, roundTripped.top, EPSILON)
        assertEquals(originalNormalized.width, roundTripped.width, EPSILON)
        assertEquals(originalNormalized.height, roundTripped.height, EPSILON)
    }

    @Test
    fun presetPlacements_computeExpectedCornerCoordinates() {
        val constraints = PdfStampConstraints.Default
        val m = constraints.marginPt
        val w = constraints.defaultWidthPt
        val h = constraints.defaultHeightPt

        val bottomRight = PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.BOTTOM_RIGHT, a4Page, constraints)
        assertEquals(a4Page.widthPt - m - w, bottomRight.llx, EPSILON)
        assertEquals(m, bottomRight.lly, EPSILON)
        assertEquals(a4Page.widthPt - m, bottomRight.urx, EPSILON)
        assertEquals(m + h, bottomRight.ury, EPSILON)

        val bottomLeft = PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.BOTTOM_LEFT, a4Page, constraints)
        assertEquals(m, bottomLeft.llx, EPSILON)
        assertEquals(m, bottomLeft.lly, EPSILON)
        assertEquals(m + w, bottomLeft.urx, EPSILON)
        assertEquals(m + h, bottomLeft.ury, EPSILON)

        val topRight = PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.TOP_RIGHT, a4Page, constraints)
        assertEquals(a4Page.widthPt - m - w, topRight.llx, EPSILON)
        assertEquals(a4Page.heightPt - m - h, topRight.lly, EPSILON)
        assertEquals(a4Page.widthPt - m, topRight.urx, EPSILON)
        assertEquals(a4Page.heightPt - m, topRight.ury, EPSILON)

        val customSeed = PdfStampRect(llx = 123f, lly = 456f, urx = 303f, ury = 510f)
        val custom = PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.CUSTOM, a4Page, constraints, customSeed)
        assertEquals(customSeed, custom)
    }

    @Test
    fun snapToGrid_alignsCoordinatesToGridStepWithinMargins() {
        val constraints = PdfStampConstraints(marginPt = 18f)
        val unaligned = PdfStampRect(llx = 121.4f, lly = 203.2f, urx = 304.9f, ury = 259.1f)
        val snapped = PdfStampCoordinateMapper.snapToGrid(unaligned, a4Page, gridStepPt = 6f, constraints = constraints)

        assertEquals(0f, snapped.llx % 6f, EPSILON)
        assertEquals(0f, snapped.lly % 6f, EPSILON)
        assertEquals(0f, snapped.widthPt % 6f, EPSILON)
        assertEquals(0f, snapped.heightPt % 6f, EPSILON)
        assertTrue(snapped.llx >= constraints.marginPt)
        assertTrue(snapped.lly >= constraints.marginPt)
    }

    @Test
    fun toNativePadesVisiblePlacement_producesValidPlacementContract() {
        val state = PdfStampPlacementState.initial(
            previewInfo = PdfStampPreviewInfo("MARIA GARCIA LOPEZ", "12345678Z", "11/12/2026"),
            pageCount = 3,
            initialPageIndex = 2,
            pageSizePt = a4Page,
            initialPreset = PdfStampPreset.BOTTOM_RIGHT,
        )
        val placement = state.toNativePadesVisiblePlacement()

        assertEquals(3, placement.page)
        assertEquals(2, placement.resolve(pageCount = 3))
        assertTrue(placement.fits(0f, 0f, a4Page.widthPt, a4Page.heightPt))
        val width = placement.upperRightX - placement.lowerLeftX
        val height = placement.upperRightY - placement.lowerLeftY
        assertTrue(width in 100..480)
        assertTrue(height in 24..160)
        assertTrue(width >= height * 2 && width <= height * 8)
    }

    @Test
    fun stateTransitions_dragCornerResizeAndGridSnapRespectAnchorsAndBounds() {
        val initial = PdfStampPlacementState.initial(
            previewInfo = PdfStampPreviewInfo("JUAN PEREZ", "X1234567L", "11/12/2026"),
            pageCount = 2,
            initialPageIndex = 0,
            pageSizePt = a4Page,
            initialPreset = PdfStampPreset.BOTTOM_LEFT,
        )

        val dragged = initial.moveByNormalized(deltaX = 0.1f, deltaY = -0.2f)
        assertEquals(PdfStampPreset.CUSTOM, dragged.preset)
        assertTrue(dragged.normalizedBox.left > initial.normalizedBox.left)
        assertTrue(dragged.normalizedBox.top < initial.normalizedBox.top)

        // Resize TOP_RIGHT corner: left and bottom edges must stay anchored.
        val beforeResize = dragged.normalizedBox
        val resized = dragged.resizeByCorner(StampResizeCorner.TOP_RIGHT, deltaX = 0.1f, deltaY = -0.04f)
        assertEquals(beforeResize.left, resized.normalizedBox.left, EPSILON)
        assertEquals(beforeResize.bottom, resized.normalizedBox.bottom, EPSILON)
        assertTrue(resized.normalizedBox.width > beforeResize.width)
        assertTrue(resized.normalizedBox.height > beforeResize.height)

        // Resize TOP_LEFT corner: right and bottom edges must stay anchored.
        val beforeTopLeft = resized.normalizedBox
        val resizedTopLeft = resized.resizeByCorner(StampResizeCorner.TOP_LEFT, deltaX = -0.03f, deltaY = -0.02f)
        assertEquals(beforeTopLeft.right, resizedTopLeft.normalizedBox.right, EPSILON)
        assertEquals(beforeTopLeft.bottom, resizedTopLeft.normalizedBox.bottom, EPSILON)

        // Snap to grid aligns coordinates to 6 pt multiples.
        val snappedPdf = resizedTopLeft.snapToGrid(gridStepPt = 6f).toPdfRect()
        assertEquals(0f, snappedPdf.llx % 6f, 0.05f)
        assertEquals(0f, snappedPdf.lly % 6f, 0.05f)

        // Shrinking beyond min size clamps cleanly without inverting edges.
        val shrunk = resized.resizeByCorner(StampResizeCorner.BOTTOM_RIGHT, deltaX = -0.9f, deltaY = -0.9f)
        val shrunkPdf = shrunk.toPdfRect()
        assertEquals(PdfStampConstraints.DEFAULT_MIN_WIDTH_PT, shrunkPdf.widthPt, 0.05f)
        assertEquals(PdfStampConstraints.DEFAULT_MIN_HEIGHT_PT, shrunkPdf.heightPt, 0.05f)
    }

    companion object {
        private const val EPSILON = 0.001f
    }
}
