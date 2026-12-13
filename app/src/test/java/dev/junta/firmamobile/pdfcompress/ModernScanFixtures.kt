package dev.junta.firmamobile.pdfcompress

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random

internal fun encodedScan(
    channels: Int,
    pixels: ByteArray,
    setup: COSStream.() -> Unit,
): ByteArray = PDDocument().use { doc ->
    val image = PDImageXObject(doc).apply {
        width = 80
        height = 60
        bitsPerComponent = 8
        cosObject.setItem(COSName.COLORSPACE, if (channels == 1) COSName.DEVICEGRAY else COSName.DEVICERGB)
        cosObject.createRawOutputStream().use { it.write(pixels) }
        cosObject.setup()
    }
    val page = PDPage()
    doc.addPage(page)
    PDPageContentStream(doc, page).use { it.drawImage(image, 0f, 0f, 80f, 60f) }
    ByteArrayOutputStream().also(doc::save).toByteArray()
}

internal fun sampleJpeg(gray: Boolean): ByteArray {
    val type = if (gray) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_RGB
    val image = BufferedImage(80, 60, type)
    val random = Random(160057)
    for (y in 0 until 60) for (x in 0 until 80) image.setRGB(x, y, random.nextInt())
    return ByteArrayOutputStream().also { check(ImageIO.write(image, "jpg", it)) }.toByteArray()
}

internal fun ByteArray.deflated(): ByteArray = ByteArrayOutputStream().also { out ->
    DeflaterOutputStream(out).use { it.write(this) }
}.toByteArray()

/** A single revision with actual type 2 entries, packed page and/or unused compressed dictionary. */
internal fun modernPdf(
    packPage: Boolean = true,
    unused: String? = null,
    indexed: Boolean = true,
    large: Boolean = false,
    predictIndex: Boolean = false,
): ByteArray {
    val pdf = ByteArrayOutputStream()
    val offsets = IntArray(9)
    fun put(text: String) = pdf.write(text.toByteArray())
    fun start(number: Int) {
        offsets[number] = pdf.size()
        put("$number 0 obj\n")
    }
    fun stream(number: Int, dictionary: String, data: ByteArray) {
        start(number)
        val encoded = data.deflated()
        put("<< $dictionary /Filter /FlateDecode /Length ${encoded.size} >>\nstream\n")
        pdf.write(encoded)
        put("\nendstream\nendobj\n")
    }
    put("%PDF-1.7\n")
    start(1)
    put("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
    start(2)
    put("<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n")
    val page = "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 360 315] /Contents 4 0 R " +
        "/Resources << /XObject << /Im 5 0 R >> >> >>"
    if (!packPage) {
        start(3)
        put("$page\nendobj\n")
    }
    stream(4, "", "q 360 0 0 315 0 0 cm /Im Do Q\n".toByteArray())
    val width = if (large) 1600 else 80
    val height = if (large) 1400 else 60
    val pixels = Random(160069).nextBytes(width * height)
    if (large) for (y in 500..900) pixels.fill(55, y * width + 600, y * width + 1000)
    val image = "/Type /XObject /Subtype /Image /ColorSpace /DeviceGray /BitsPerComponent 8 " +
        "/DecodeParms << /Predictor 1 >> /Width $width /Height $height"
    stream(5, image, pixels)
    val members = buildList {
        if (packPage) add(3 to page)
        if (unused != null) add(7 to unused)
    }
    if (members.isNotEmpty()) {
        val body = StringBuilder()
        val header = members.joinToString("") { (id, value) ->
            val pos = body.length
            body.append(value).append('\n')
            "$id $pos "
        }
        stream(6, "/Type /ObjStm /N ${members.size} /First ${header.length}", (header + body).toByteArray())
    }
    offsets[8] = pdf.size()
    val table = ByteArrayOutputStream()
    DataOutputStream(table).use { entries ->
        offsets.forEachIndexed { id, offset ->
            val slot = members.indexOfFirst { it.first == id }
            when {
                offset > 0 && (id != 6 || indexed) -> entries.entry(1, offset, 0)
                slot >= 0 && indexed -> entries.entry(2, 6, slot)
                else -> entries.entry(0, 0, if (id == 0) 65535 else 0)
            }
        }
    }
    val params = if (predictIndex) "/DecodeParms << /Predictor 12 /Columns 7 >>" else ""
    val entries = table.toByteArray()
    val index = if (predictIndex) pngIndex(entries) else entries
    stream(8, "/Type /XRef /Size 9 /Root 1 0 R /W [1 4 2] $params", index)
    put("startxref\n${offsets[8]}\n%%EOF\n")
    return pdf.toByteArray()
}

private fun DataOutputStream.entry(type: Int, offset: Int, generation: Int) {
    writeByte(type)
    writeInt(offset)
    writeShort(generation)
}

private fun pngIndex(entries: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    for (index in entries.indices) {
        if (index % 7 == 0) out.write(2)
        out.write(entries[index] - entries.getOrElse(index - 7) { 0 })
    }
    return out.toByteArray()
}
