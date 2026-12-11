package dev.junta.firmamobile.ui.stamp

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.junta.firmamobile.afirma.servlet.NativePadesGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PdfStampCoordinateMapperTest {
    private val a4Page = PdfPageSize.A4 // 595 x 842 pt
    private val a4Geometry = PdfPageGeometry(a4Page)
    private val screenSize = ScreenPageSize(widthPx = 595f, heightPx = 842f)
    private val zeroMarginConstraints = PdfStampConstraints(marginPt = 0f)
    private val samplePreviewInfo = PdfStampPreviewInfo("MARIA GARCIA LOPEZ", "12345678Z", "11/12/2026")

    @Test
    fun screenToPdf_invertsYAxisFromTopLeftToBottomLeft() {
        val topRect = ScreenStampRect(xPx = 50f, yPx = 40f, widthPx = 200f, heightPx = 60f)
        val topPdf = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(topRect, screenSize, a4Geometry, zeroMarginConstraints),
        )

        assertEquals(50f, topPdf.llx, EPSILON)
        assertEquals(250f, topPdf.urx, EPSILON)
        assertEquals(a4Page.heightPt - 40f, topPdf.ury, EPSILON)
        assertEquals(a4Page.heightPt - 100f, topPdf.lly, EPSILON)

        val bottomRect = ScreenStampRect(xPx = 50f, yPx = 742f, widthPx = 200f, heightPx = 60f)
        val bottomPdf = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(bottomRect, screenSize, a4Geometry, zeroMarginConstraints),
        )

        assertEquals(40f, bottomPdf.lly, EPSILON)
        assertEquals(100f, bottomPdf.ury, EPSILON)
        assertTrue(topPdf.lly > bottomPdf.ury)
    }

    @Test
    fun screenToPdf_clampsAtAllFourPageEdgesWithMargins() {
        val margin = PdfStampConstraints.DEFAULT_MARGIN_PT // 18 pt
        val constraints = PdfStampConstraints(marginPt = margin)

        val leftOverflow = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = -120f, yPx = 300f, widthPx = 180f, heightPx = 54f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(margin, leftOverflow.llx, EPSILON)
        assertEquals(margin + 180f, leftOverflow.urx, EPSILON)

        val rightOverflow = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 550f, yPx = 300f, widthPx = 180f, heightPx = 54f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(a4Page.widthPt - margin, rightOverflow.urx, EPSILON)
        assertEquals(a4Page.widthPt - margin - 180f, rightOverflow.llx, EPSILON)

        val topOverflow = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 200f, yPx = -90f, widthPx = 180f, heightPx = 54f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(a4Page.heightPt - margin, topOverflow.ury, EPSILON)
        assertEquals(a4Page.heightPt - margin - 54f, topOverflow.lly, EPSILON)

        val bottomOverflow = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 200f, yPx = 830f, widthPx = 180f, heightPx = 54f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(margin, bottomOverflow.lly, EPSILON)
        assertEquals(margin + 54f, bottomOverflow.ury, EPSILON)
    }

    @Test
    fun screenToPdf_enforcesMinimumMaximumAndAspectRatio2To8() {
        val constraints = PdfStampConstraints.Default

        val tinyPdf = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 100f, yPx = 200f, widthPx = 12f, heightPx = 5f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(constraints.minWidthPt, tinyPdf.widthPt, EPSILON)
        assertEquals(constraints.minHeightPt, tinyPdf.heightPt, EPSILON)

        // Too tall (aspect < 2): width=100, height=160 -> width coerced to at least 2 * height = 320.
        val tooTallPdf = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 100f, yPx = 200f, widthPx = 100f, heightPx = 160f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertTrue(tooTallPdf.widthPt >= tooTallPdf.heightPt * 2f)
        assertTrue(tooTallPdf.widthPt <= tooTallPdf.heightPt * 8f)

        // Too wide (aspect > 8): width=480, height=24 -> width coerced to at most 8 * height = 192.
        val tooWidePdf = requireNotNull(
            PdfStampCoordinateMapper.screenToPdf(
                ScreenStampRect(xPx = 50f, yPx = 200f, widthPx = 480f, heightPx = 24f),
                screenSize,
                a4Geometry,
                constraints,
            ),
        )
        assertEquals(24f, tooWidePdf.heightPt, EPSILON)
        assertEquals(192f, tooWidePdf.widthPt, EPSILON)

        // Narrow valid page (120x842): max usable width is 100pt, so height must not exceed 50pt (aspect >= 2).
        val narrowGeometry = PdfPageGeometry(PdfPageSize(widthPt = 120f, heightPt = 842f))
        val narrowPdf = requireNotNull(
            PdfStampCoordinateMapper.clampPdfRect(
                PdfStampRect(llx = 0f, lly = 100f, urx = 120f, ury = 260f),
                narrowGeometry,
                constraints,
            ),
        )
        assertTrue(narrowPdf.widthPt >= narrowPdf.heightPt * 2f)
        assertTrue(narrowPdf.widthPt <= narrowPdf.heightPt * 8f)
    }

    @Test
    fun roundTrip_integerParityBetweenPreviewAndNativePlacement() {
        val scaledScreen = ScreenPageSize(widthPx = 1080f, heightPx = 1528f)
        val rawScreen = ScreenStampRect(xPx = 216.4f, yPx = 916.8f, widthPx = 324.7f, heightPx = 108.3f)

        val pdf = requireNotNull(PdfStampCoordinateMapper.screenToPdf(rawScreen, scaledScreen, a4Geometry))
        assertEquals(pdf.llx.roundToInt().toFloat(), pdf.llx, 0f)
        assertEquals(pdf.lly.roundToInt().toFloat(), pdf.lly, 0f)
        assertEquals(pdf.urx.roundToInt().toFloat(), pdf.urx, 0f)
        assertEquals(pdf.ury.roundToInt().toFloat(), pdf.ury, 0f)

        // Round-trip from clamped PDF rect to screen and back is exact.
        val screenBack = PdfStampCoordinateMapper.pdfToScreen(pdf, a4Geometry, scaledScreen)
        val pdfAgain = requireNotNull(PdfStampCoordinateMapper.screenToPdf(screenBack, scaledScreen, a4Geometry))
        assertEquals(pdf, pdfAgain)

        // Exact integer parity with NativePadesVisiblePlacement (zero silent coercion).
        val result = PdfStampCoordinateMapper.toNativePadesVisiblePlacement(pdf, a4Geometry, page = 1)
        val valid = result as NativePlacementResult.Valid
        assertEquals(pdf.llx.toInt(), valid.placement.lowerLeftX)
        assertEquals(pdf.lly.toInt(), valid.placement.lowerLeftY)
        assertEquals(pdf.urx.toInt(), valid.placement.upperRightX)
        assertEquals(pdf.ury.toInt(), valid.placement.upperRightY)
    }

    @Test
    fun presetPlacements_computeExpectedCornerCoordinates() {
        val constraints = PdfStampConstraints.Default
        val m = constraints.marginPt
        val w = constraints.defaultWidthPt
        val h = constraints.defaultHeightPt

        val bottomRight = requireNotNull(
            PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.BOTTOM_RIGHT, a4Geometry, constraints),
        )
        assertEquals(a4Page.widthPt - m - w, bottomRight.llx, EPSILON)
        assertEquals(m, bottomRight.lly, EPSILON)
        assertEquals(a4Page.widthPt - m, bottomRight.urx, EPSILON)
        assertEquals(m + h, bottomRight.ury, EPSILON)

        val bottomLeft = requireNotNull(
            PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.BOTTOM_LEFT, a4Geometry, constraints),
        )
        assertEquals(m, bottomLeft.llx, EPSILON)
        assertEquals(m, bottomLeft.lly, EPSILON)
        assertEquals(m + w, bottomLeft.urx, EPSILON)
        assertEquals(m + h, bottomLeft.ury, EPSILON)

        val topRight = requireNotNull(
            PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.TOP_RIGHT, a4Geometry, constraints),
        )
        assertEquals(a4Page.widthPt - m - w, topRight.llx, EPSILON)
        assertEquals(a4Page.heightPt - m - h, topRight.lly, EPSILON)
        assertEquals(a4Page.widthPt - m, topRight.urx, EPSILON)
        assertEquals(a4Page.heightPt - m, topRight.ury, EPSILON)

        val customSeed = PdfStampRect(llx = 123f, lly = 456f, urx = 303f, ury = 510f)
        val custom = requireNotNull(
            PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.CUSTOM, a4Geometry, constraints, customSeed),
        )
        assertEquals(customSeed, custom)
    }

    @Test
    fun snapToGrid_alignsCoordinatesToGridStepWithinMargins() {
        val constraints = PdfStampConstraints(marginPt = 18f)
        val unaligned = PdfStampRect(llx = 121.4f, lly = 203.2f, urx = 304.9f, ury = 259.1f)
        val snapped = requireNotNull(
            PdfStampCoordinateMapper.snapToGrid(unaligned, a4Geometry, gridStepPt = 6f, constraints = constraints),
        )

        assertEquals(0f, snapped.llx % 6f, EPSILON)
        assertEquals(0f, snapped.lly % 6f, EPSILON)
        assertEquals(0f, snapped.widthPt % 6f, EPSILON)
        assertEquals(0f, snapped.heightPt % 6f, EPSILON)
        assertTrue(snapped.llx >= constraints.marginPt)
        assertTrue(snapped.lly >= constraints.marginPt)
    }

    @Test
    fun tinyAndNarrowPages_returnPageTooSmallValidationError() {
        val tinyGeometry = PdfPageGeometry(PdfPageSize(widthPt = 80f, heightPt = 20f))
        assertNull(PdfStampCoordinateMapper.presetPdfRect(PdfStampPreset.BOTTOM_RIGHT, tinyGeometry))
        assertNull(
            PdfStampCoordinateMapper.clampPdfRect(
                PdfStampRect(0f, 0f, 80f, 20f),
                tinyGeometry,
            ),
        )

        val tinyState = PdfStampPlacementState.initial(
            previewInfo = samplePreviewInfo,
            pageCount = 1,
            initialPageIndex = 0,
            pageGeometry = tinyGeometry,
        )
        assertEquals(PlacementValidationError.PAGE_TOO_SMALL, tinyState.validationError)
        assertNull(tinyState.toPdfRect())
        assertEquals(
            NativePlacementResult.Invalid(PlacementValidationError.PAGE_TOO_SMALL),
            tinyState.toNativePadesVisiblePlacement(),
        )

        val narrowTooSmall = PdfStampPlacementState.initial(
            previewInfo = samplePreviewInfo,
            pageGeometry = PdfPageGeometry(PdfPageSize(widthPt = 99f, heightPt = 500f)),
        )
        assertEquals(PlacementValidationError.PAGE_TOO_SMALL, narrowTooSmall.validationError)
    }

    @Test
    fun pageAbove2000_returnsPageOutOfRangeValidationError() {
        val state = PdfStampPlacementState.initial(
            previewInfo = samplePreviewInfo,
            pageCount = 2_005,
            initialPageIndex = 2_000, // 1-based page 2001
            pageGeometry = a4Geometry,
        )
        assertEquals(PlacementValidationError.PAGE_OUT_OF_RANGE, state.validationError)
        assertNull(state.toPdfRect())
        assertEquals(
            NativePlacementResult.Invalid(PlacementValidationError.PAGE_OUT_OF_RANGE),
            state.toNativePadesVisiblePlacement(),
        )
    }

    @Test
    fun rotationsAndNonZeroCropOrigin_alignWithNativePadesGeometry() {
        val rotations = listOf(0, 90, 180, 270)
        val mediaWidth = 600f
        val mediaHeight = 400f
        val originX = 20f
        val originY = 30f

        for (rotation in rotations) {
            val geometry = PdfPageGeometry(
                pageSizePt = PdfPageSize(widthPt = mediaWidth, heightPt = mediaHeight),
                cropOriginPt = PdfPoint(xPt = originX, yPt = originY),
                rotationDegrees = rotation,
            )
            val state = PdfStampPlacementState.initial(
                previewInfo = samplePreviewInfo,
                pageCount = 2,
                initialPageIndex = 1,
                pageGeometry = geometry,
                initialPreset = PdfStampPreset.BOTTOM_RIGHT,
            )
            assertNull("Expected valid state for rotation $rotation", state.validationError)
            val previewRect = requireNotNull(state.toPdfRect())
            val placement = (state.toNativePadesVisiblePlacement() as NativePlacementResult.Valid).placement

            // Exact integer parity between preview and native placement.
            assertEquals(previewRect.llx.toInt(), placement.lowerLeftX)
            assertEquals(previewRect.lly.toInt(), placement.lowerLeftY)
            assertEquals(previewRect.urx.toInt(), placement.upperRightX)
            assertEquals(previewRect.ury.toInt(), placement.upperRightY)

            // Verify end-to-end resolution against NativePadesGeometry.
            val page = PDPage(PDRectangle(originX, originY, mediaWidth, mediaHeight)).apply {
                this.rotation = rotation
            }
            val resolved = NativePadesGeometry.resolve(page, state.pageIndex, placement)
            assertEquals(state.pageIndex, resolved.pageIndex)
            assertEquals(rotation, resolved.rotation)
            assertEquals(previewRect.widthPt, resolved.displayWidth, EPSILON)
            assertEquals(previewRect.heightPt, resolved.displayHeight, EPSILON)
        }
    }

    @Test
    fun stateTransitions_dragCornerResizeSnapAndSnapshotSyncRespectInvariants() {
        val initial = PdfStampPlacementState.initial(
            previewInfo = samplePreviewInfo,
            pageCount = 2,
            initialPageIndex = 0,
            pageGeometry = a4Geometry,
            initialPreset = PdfStampPreset.BOTTOM_LEFT,
        )

        val dragged = initial.moveByNormalized(deltaX = 0.1f, deltaY = -0.2f)
        assertEquals(PdfStampPreset.CUSTOM, dragged.preset)
        assertTrue(dragged.normalizedBox.left > initial.normalizedBox.left)
        assertTrue(dragged.normalizedBox.top < initial.normalizedBox.top)

        // Resize TOP_RIGHT corner: left and bottom edges must stay anchored, and aspect stays 2..8.
        val beforeResize = requireNotNull(dragged.toPdfRect())
        val resized = dragged.resizeByCorner(StampResizeCorner.TOP_RIGHT, deltaX = 0.1f, deltaY = -0.04f)
        val afterResize = requireNotNull(resized.toPdfRect())
        assertEquals(beforeResize.llx, afterResize.llx, 0f)
        assertEquals(beforeResize.lly, afterResize.lly, 0f)
        assertTrue(afterResize.widthPt > beforeResize.widthPt)
        assertTrue(afterResize.heightPt > beforeResize.heightPt)
        assertTrue(afterResize.widthPt >= afterResize.heightPt * 2f)
        assertTrue(afterResize.widthPt <= afterResize.heightPt * 8f)

        // Resize TOP_LEFT corner: right and bottom edges must stay anchored.
        val beforeTopLeft = requireNotNull(resized.toPdfRect())
        val resizedTopLeft = resized.resizeByCorner(StampResizeCorner.TOP_LEFT, deltaX = -0.03f, deltaY = -0.02f)
        val afterTopLeft = requireNotNull(resizedTopLeft.toPdfRect())
        assertEquals(beforeTopLeft.urx, afterTopLeft.urx, 0f)
        assertEquals(beforeTopLeft.lly, afterTopLeft.lly, 0f)

        // Snap to grid aligns coordinates to 6 pt multiples.
        val snappedPdf = requireNotNull(resizedTopLeft.snapToGrid(gridStepPt = 6f).toPdfRect())
        assertEquals(0f, snappedPdf.llx % 6f, EPSILON)
        assertEquals(0f, snappedPdf.lly % 6f, EPSILON)

        // Atomic snapshot update syncs digest, page index, rotation, and crop origin.
        val snapshot = PdfPagePreviewSnapshot(
            documentDigest = "sha256:abc123",
            pageIndex = 1,
            pageSizePt = PdfPageSize(widthPt = 400f, heightPt = 600f),
            cropOriginPt = PdfPoint(xPt = 12f, yPt = 24f),
            rotationDegrees = 90,
            bitmap = null,
            isLoading = true,
        )
        val synced = initial.withSnapshot(snapshot)
        assertEquals("sha256:abc123", synced.documentDigest)
        assertEquals(1, synced.pageIndex)
        assertEquals(90, synced.rotationDegrees)
        assertEquals(PdfPoint(12f, 24f), synced.cropOriginPt)
        assertNull(synced.validationError)
        assertNotNull(synced.toPdfRect())
    }

    companion object {
        private const val EPSILON = 0.001f
    }
}
