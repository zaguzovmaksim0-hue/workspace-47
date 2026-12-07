package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions

/** Fixed PDF appearance: no portal-controlled text, font loading, JavaScript,
 * template substitution, actions or external resources. */
internal object NativePadesVisibleWidget {
    private const val PDF_HEADER_BYTES = 5
    private const val SCRATCH_BYTES = 16L * 1024 * 1024
    private const val STAMP_WIDTH = 160f
    private const val STAMP_HEIGHT = 32f
    private const val STAMP = "q 1 1 1 rg 0 0 160 32 re f 0 0 0 RG 1 w 1 1 158 30 re S " +
        "0 0 0 rg BT /F1 14 Tf 12 11 Td (Digitally signed) Tj ET Q\n"

    fun validate(pdf: ByteArray, placement: NativePadesVisiblePlacement): Int? = runCatching {
        require(pdf.size in PDF_HEADER_BYTES..NativeAfirmaLimits.PDF_INPUT_BYTES)
        PDDocument.load(pdf, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES)).use {
            require(!it.isEncrypted)
            pageIndex(it, placement) + 1
        }
    }.getOrNull()

    fun pageIndex(document: PDDocument, placement: NativePadesVisiblePlacement): Int {
        val index = placement.resolve(document.numberOfPages)
        val page = document.getPage(index)
        require(fits(page.mediaBox, placement) && fits(page.cropBox, placement))
        return index
    }

    private fun fits(box: PDRectangle, placement: NativePadesVisiblePlacement): Boolean =
        placement.fits(box.lowerLeftX, box.lowerLeftY, box.upperRightX, box.upperRightY)

    fun addSignature(document: PDDocument, signature: PDSignature, options: SignatureOptions,
        placement: NativePadesVisiblePlacement?) {
        val page = placement?.let { pageIndex(document, it) }
        page?.let { options.setPage(it) }
        document.addSignature(signature, options)
        if (placement != null) attach(document, signature, placement, checkNotNull(page))
    }

    private fun attach(document: PDDocument, signature: PDSignature,
        placement: NativePadesVisiblePlacement, index: Int) {
        val page = document.getPage(index)
        val widget = document.signatureFields.single { it.signature.cosObject == signature.cosObject }.widgets.single()
        widget.rectangle = PDRectangle(placement.lowerLeftX.toFloat(), placement.lowerLeftY.toFloat(),
            (placement.upperRightX - placement.lowerLeftX).toFloat(),
            (placement.upperRightY - placement.lowerLeftY).toFloat())
        widget.appearance = PDAppearanceDictionary().apply { setNormalAppearance(appearance(document)) }
        widget.page = page
        widget.isPrinted = true
        widget.cosObject.isNeedToBeUpdated = true
        // PDFBox 2.0.27 returns early for a non-visible signature. Explicitly
        // append the widget to a new direct Annots array before incremental signing.
        val annotations = page.annotations
        page.annotations = annotations
        annotations.add(widget)
        page.cosObject.isNeedToBeUpdated = true
    }

    private fun appearance(document: PDDocument): PDAppearanceStream = PDAppearanceStream(document).apply {
        bBox = PDRectangle(STAMP_WIDTH, STAMP_HEIGHT)
        val font = COSDictionary().apply {
            setName(COSName.TYPE, "Font")
            setName(COSName.SUBTYPE, "Type1")
            setName(COSName.getPDFName("BaseFont"), "Helvetica")
        }
        val fonts = COSDictionary().apply { setItem(COSName.getPDFName("F1"), font) }
        val resources = COSDictionary().apply { setItem(COSName.FONT, fonts) }
        cosObject.setItem(COSName.RESOURCES, resources)
        cosObject.createOutputStream().use { it.write(STAMP.toByteArray(Charsets.US_ASCII)) }
    }

    fun matches(document: PDDocument, signature: PDSignature, placement: NativePadesVisiblePlacement?): Boolean {
        val widget = document.signatureFields.single { it.signature.cosObject == signature.cosObject }.widgets.single()
        val rectangle = widget.rectangle ?: return false
        return if (placement == null) rectangle.width == 0f && rectangle.height == 0f
        else matchesVisible(document.getPage(pageIndex(document, placement)), widget, rectangle, placement)
    }

    private fun matchesVisible(page: PDPage, widget: PDAnnotationWidget,
        rectangle: PDRectangle, placement: NativePadesVisiblePlacement): Boolean =
        rectangle.lowerLeftX == placement.lowerLeftX.toFloat() &&
            rectangle.lowerLeftY == placement.lowerLeftY.toFloat() &&
            rectangle.upperRightX == placement.upperRightX.toFloat() &&
            rectangle.upperRightY == placement.upperRightY.toFloat() &&
            widget.page?.cosObject == page.cosObject && attachedOnce(page, widget.cosObject) &&
            visibleFlags(widget) &&
            widget.appearance?.normalAppearance?.appearanceStream?.bBox?.let {
                it.width == STAMP_WIDTH && it.height == STAMP_HEIGHT
            } == true

    private fun visibleFlags(widget: PDAnnotationWidget): Boolean =
        widget.isPrinted && !widget.isHidden && !widget.isInvisible && !widget.isNoView

    private fun attachedOnce(page: PDPage, widget: COSDictionary): Boolean =
        page.annotations.count { it.cosObject == widget } == 1
}
