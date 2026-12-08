package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream

/** A fixed, auditable normal appearance. */
internal object NativePadesStamp {
    private const val STAMP_WIDTH = 160f
    private const val STAMP_HEIGHT = 32f
    private const val STAMP = "q 1 1 1 rg 0 0 160 32 re f 0 0 0 RG 1 w 1 1 158 30 re S " +
        "0 0 0 rg BT /F1 14 Tf 12 11 Td (Digitally signed) Tj ET Q\n"

    private fun matrix(resolved: NativePadesGeometry) = COSArray().apply {
        resolved.matrix(STAMP_WIDTH, STAMP_HEIGHT).forEach { add(COSFloat(it)) }
    }

    fun appearance(document: PDDocument, resolved: NativePadesGeometry): PDAppearanceStream =
        PDAppearanceStream(document).apply {
            bBox = PDRectangle(STAMP_WIDTH, STAMP_HEIGHT)
            cosObject.setItem(COSName.MATRIX, matrix(resolved))
            cosObject.setItem(COSName.RESOURCES, resources())
            cosObject.createOutputStream().use { it.write(STAMP.toByteArray(Charsets.US_ASCII)) }
        }

    private fun resources(): COSDictionary {
        val font = COSDictionary().apply {
            setName(COSName.TYPE, "Font")
            setName(COSName.SUBTYPE, "Type1")
            setName(COSName.getPDFName("BaseFont"), "Helvetica")
        }
        val fonts = COSDictionary().apply { setItem(COSName.getPDFName("F1"), font) }
        return COSDictionary().apply { setItem(COSName.FONT, fonts) }
    }

    fun matches(widget: PDAnnotationWidget, resolved: NativePadesGeometry): Boolean = runCatching {
        val stream = checkNotNull(widget.appearance?.normalAppearance?.appearanceStream)
        val bbox = checkNotNull(stream.bBox)
        val actual = stream.cosObject.getDictionaryObject(COSName.MATRIX) as COSArray
        NativePadesRect.from(bbox) == NativePadesRect(0f, 0f, STAMP_WIDTH, STAMP_HEIGHT) &&
            actual.toFloatArray().toList() == resolved.matrix(STAMP_WIDTH, STAMP_HEIGHT) &&
            NativePadesWidgetHistory.fingerprint(stream.cosObject.getDictionaryObject(COSName.RESOURCES)) ==
            NativePadesWidgetHistory.fingerprint(resources()) &&
            stream.cosObject.createInputStream().use { input ->
                STAMP.all { input.read() == it.code } && input.read() == -1
            }
    }.getOrDefault(false)
}
