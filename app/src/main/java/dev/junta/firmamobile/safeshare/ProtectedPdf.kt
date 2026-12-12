package dev.junta.firmamobile.safeshare

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.InflaterInputStream

private const val MAX_OUTPUT = 8 * 1024 * 1024
private const val RGB = 3
private const val CHANNEL_BITS = 8
private const val CHANNEL_MASK = 255
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val RED_WEIGHT = 299
private const val GREEN_WEIGHT = 587
private const val BLUE_WEIGHT = 114
private const val WEIGHT_DIVISOR = 1000
private const val ROW_BATCH = 32
private const val PIXELS_PER_POINT = 2f

internal class RasterReceipt(val width: Int, val height: Int, val digest: ByteArray)

/** A fresh page with one lossless RGB stream. Never import a PDF page or copy source image bytes. */
internal fun PDDocument.embedProtectedRaster(
    bitmap: Bitmap,
    grayscale: Boolean,
    checkpoint: () -> Unit,
): RasterReceipt {
    val image = PDImageXObject(this).apply {
        width = bitmap.width
        height = bitmap.height
        bitsPerComponent = CHANNEL_BITS
        colorSpace = PDDeviceRGB.INSTANCE
    }
    val digest = MessageDigest.getInstance("SHA-256")
    image.cosObject.createOutputStream(COSName.FLATE_DECODE).use { stream ->
        bitmap.writeRgb(stream, digest, grayscale, checkpoint)
    }
    val box = PDRectangle(bitmap.width / PIXELS_PER_POINT, bitmap.height / PIXELS_PER_POINT)
    val page = PDPage(box)
    addPage(page)
    PDPageContentStream(this, page).use { it.drawImage(image, 0f, 0f, box.width, box.height) }
    return RasterReceipt(bitmap.width, bitmap.height, digest.digest())
}

private fun Bitmap.writeRgb(stream: OutputStream, digest: MessageDigest, grayscale: Boolean, checkpoint: () -> Unit) {
    val colors = IntArray(width)
    val rgb = ByteArray(colors.size * RGB)
    try {
        for (y in 0 until height) {
            if (y % ROW_BATCH == 0) checkpoint()
            getPixels(colors, 0, colors.size, 0, y, colors.size, 1)
            colors.toRgb(rgb, grayscale)
            digest.update(rgb)
            stream.write(rgb)
        }
    } finally {
        colors.fill(0)
        rgb.fill(0)
    }
}

private fun IntArray.toRgb(rgb: ByteArray, grayscale: Boolean) {
    var index = 0
    for (pixel in this) {
        val r = (pixel ushr RED_SHIFT) and CHANNEL_MASK
        val g = (pixel ushr GREEN_SHIFT) and CHANNEL_MASK
        val b = pixel and CHANNEL_MASK
        if (grayscale) {
            val gray = ((RED_WEIGHT * r + GREEN_WEIGHT * g + BLUE_WEIGHT * b) / WEIGHT_DIVISOR).toByte()
            rgb[index++] = gray
            rgb[index++] = gray
            rgb[index++] = gray
        } else {
            rgb[index++] = r.toByte()
            rgb[index++] = g.toByte()
            rgb[index++] = b.toByte()
        }
    }
}

/** No grow-and-copy buffer, file spill, incremental save, or handoff before the reopen check. */
internal class ProtectedPdfBuffer : OutputStream() {
    private val bytes = ByteArray(MAX_OUTPUT)
    private var length = 0

    override fun write(value: Int) {
        require(length < bytes.size)
        bytes[length++] = value.toByte()
    }

    override fun write(source: ByteArray, offset: Int, count: Int) {
        require(count in 0..bytes.size - length)
        source.copyInto(bytes, length, offset, offset + count)
        length += count
    }

    fun wipe() = bytes.fill(0)

    fun verifiedCopy(receipts: List<RasterReceipt>, checkpoint: () -> Unit): ByteArray {
        checkpoint()
        val candidate = bytes.copyOf(length)
        var verified = false
        try {
            PDDocument.load(candidate, "", null, null, safeShareMemory()).use { doc ->
                require(receipts.isNotEmpty() && doc.numberOfPages == receipts.size)
                require(doc.documentCatalog.acroForm == null && doc.documentCatalog.names == null)
                require(doc.documentCatalog.metadata == null && doc.documentCatalog.openAction == null)
                require(doc.document.trailer.getDictionaryObject(COSName.INFO) == null)
                receipts.forEachIndexed { index, receipt ->
                    doc.getPage(index).verifyRaster(receipt, checkpoint)
                }
            }
            checkpoint()
            verified = true
            return candidate
        } finally {
            if (!verified) candidate.fill(0)
        }
    }
}

private fun PDPage.verifyRaster(receipt: RasterReceipt, checkpoint: () -> Unit) {
    require(rotation == 0 && annotations.isEmpty() && !resources.fontNames.any())
    require(mediaBox.width * PIXELS_PER_POINT == receipt.width.toFloat())
    require(mediaBox.height * PIXELS_PER_POINT == receipt.height.toFloat())
    val image = resources.getXObject(resources.xObjectNames.single()) as PDImageXObject
    require(image.width == receipt.width && image.height == receipt.height)
    require(image.bitsPerComponent == CHANNEL_BITS && image.colorSpace is PDDeviceRGB)
    require(image.mask == null && image.softMask == null && image.metadata == null)
    require(image.cosObject.getDictionaryObject(COSName.FILTER) == COSName.FLATE_DECODE)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = receipt.width * receipt.height * RGB
    try {
        InflaterInputStream(image.cosObject.createRawInputStream()).use { stream ->
            while (remaining > 0) {
                checkpoint()
                val read = stream.read(buffer, 0, minOf(remaining, buffer.size))
                require(read > 0)
                remaining -= read
                digest.update(buffer, 0, read)
            }
            require(stream.read() == -1)
        }
        require(MessageDigest.isEqual(receipt.digest, digest.digest()))
    } finally {
        buffer.fill(0)
    }
}
