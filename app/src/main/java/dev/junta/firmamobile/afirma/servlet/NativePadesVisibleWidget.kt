package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import java.security.cert.X509Certificate

/** Locally composed PDF appearance: no portal-controlled text, resources or actions. */
internal object NativePadesVisibleWidget {
    private const val PDF_HEADER_BYTES = 5
    private const val SCRATCH_BYTES = 16L * 1024 * 1024
    private const val PRINT_FLAG = 4

    fun validate(pdf: ByteArray, placement: NativePadesVisiblePlacement): Int? =
        resolve(pdf, placement)?.let { it.pageIndex + 1 }

    fun resolve(pdf: ByteArray, placement: NativePadesVisiblePlacement): NativePadesGeometry? = runCatching {
        require(pdf.size in PDF_HEADER_BYTES..NativeAfirmaLimits.PDF_INPUT_BYTES)
        PDDocument.load(pdf, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES)).use {
            require(!it.isEncrypted)
            geometry(it, placement).also { resolved -> rejectOverlap(it, resolved) }
        }
    }.getOrNull()

    private fun geometry(document: PDDocument, placement: NativePadesVisiblePlacement): NativePadesGeometry {
        val index = placement.resolve(document.numberOfPages)
        return NativePadesGeometry.resolve(document.getPage(index), index, placement)
    }

    private fun rejectOverlap(document: PDDocument, geometry: NativePadesGeometry) {
        val page = document.getPage(geometry.pageIndex)
        val signatureWidgets = document.signatureFields.flatMap { it.widgets }
        val onPage = page.annotations.filter { annotation ->
            signatureWidgets.any { it.cosObject === annotation.cosObject } ||
                annotation is PDAnnotationWidget && annotation.cosObject.getNameAsString(COSName.FT) == "Sig"
        } + signatureWidgets.filter { it.page?.cosObject === page.cosObject }
        for (widget in onPage) {
            val rect = NativePadesRect.from(requireNotNull(widget.rectangle))
            require(listOf(rect.left, rect.bottom, rect.right, rect.top).all { it.isFinite() })
            require(rect.valid() || rect.width == 0f && rect.height == 0f)
            require(!rect.valid() || !rect.intersects(geometry.rect))
        }
    }

    @JvmOverloads
    fun addSignature(document: PDDocument, signature: PDSignature, options: SignatureOptions,
        placement: NativePadesVisiblePlacement?, signer: X509Certificate? = null) {
        val resolved = placement?.let { geometry(document, it) }
        if (resolved != null) {
            rejectOverlap(document, resolved)
            options.setPage(resolved.pageIndex)
        }
        // Separate arrays BEFORE PDFBox appends to AcroForm.Fields.
        val form = document.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        val fields = form?.getDictionaryObject(COSName.FIELDS)
        for (page in document.pages) {
            if (fields != null && page.cosObject.getDictionaryObject(COSName.ANNOTS) === fields) cloneAnnotations(page)
        }
        document.addSignature(signature, options)
        if (resolved != null) attach(document, signature, resolved, signer)
    }

    private fun cloneAnnotations(page: PDPage): COSArray {
        val source = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        val copy = COSArray()
        if (source != null) for (index in 0 until source.size()) copy.add(source.get(index))
        if (source != null) {
            page.cosObject.setItem(COSName.ANNOTS, copy)
            page.cosObject.isNeedToBeUpdated = true
        }
        return copy
    }

    private fun attach(document: PDDocument, signature: PDSignature, resolved: NativePadesGeometry,
        signer: X509Certificate?) {
        val page = document.getPage(resolved.pageIndex)
        val widget = widget(document, signature)
        widget.rectangle = resolved.rect.pdf()
        widget.appearance = PDAppearanceDictionary().apply {
            val caption = NativePadesCaption.forSigner(signer, signature.signDate?.toInstant())
            setNormalAppearance(NativePadesStamp.appearance(document, resolved, caption))
        }
        widget.page = page
        widget.cosObject.setInt(COSName.F, PRINT_FLAG)
        widget.cosObject.isNeedToBeUpdated = true
        val annotations = cloneAnnotations(page)
        if ((0 until annotations.size()).none { annotations.getObject(it) === widget.cosObject }) {
            annotations.add(widget.cosObject)
        }
        page.cosObject.setItem(COSName.ANNOTS, annotations)
        page.cosObject.isNeedToBeUpdated = true
        check(membership(document, widget) == listOf(resolved.pageIndex))
    }

    private fun widget(document: PDDocument, signature: PDSignature): PDAnnotationWidget =
        document.signatureFields.single { it.signature.cosObject === signature.cosObject }.widgets.single()

    @JvmOverloads
    fun matches(document: PDDocument, signature: PDSignature, placement: NativePadesVisiblePlacement?,
        signer: X509Certificate? = null): Boolean {
        val widget = widget(document, signature)
        val rectangle = widget.rectangle ?: return false
        return if (placement == null) rectangle.width == 0f && rectangle.height == 0f
        else {
            val resolved = geometry(document, placement)
            val caption = NativePadesCaption.forSigner(signer, signature.signDate?.toInstant())
            NativePadesRect.from(rectangle) == resolved.rect &&
                widget.page?.cosObject === document.getPage(resolved.pageIndex).cosObject &&
                membership(document, widget) == listOf(resolved.pageIndex) &&
                widget.cosObject.getInt(COSName.F) == PRINT_FLAG && NativePadesStamp.matches(widget, resolved, caption)
        }
    }

    private fun membership(document: PDDocument, widget: PDAnnotationWidget): List<Int> =
        document.pages.flatMapIndexed { index, page ->
            page.annotations.filter { it.cosObject === widget.cosObject }.map { index }
        }
}
