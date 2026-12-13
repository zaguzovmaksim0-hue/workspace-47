package dev.junta.firmamobile.pdfcompress

import android.graphics.Bitmap
import android.graphics.Color
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import java.io.DataInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs

private const val RGB = 3
private const val BITS = 8
private const val BATCH_ROWS = 32
private const val MASK = 255
private const val TIFF = 2
private const val PNG_MIN = 10
private const val PNG_MAX = 15
private const val AVERAGE = 3
private const val PAETH = 4

internal fun COSDictionary.singleEntry(key: COSName): COSBase? {
    val value = getDictionaryObject(key)
    if (value !is COSArray) return value
    require(value.size() == 1)
    return value.getObject(0)
}

internal fun COSStream.componentCount(): Int = when (getDictionaryObject(COSName.COLORSPACE)) {
    COSName.DEVICEGRAY -> 1
    COSName.DEVICERGB -> RGB
    else -> error("Unsupported colour space")
}

private val allowed = setOf(COSName.PREDICTOR, COSName.COLUMNS, COSName.COLORS, COSName.BITS_PER_COMPONENT)

internal fun COSStream.predictorFor(width: Int, channels: Int, jpeg: Boolean): Int {
    val params = singleEntry(COSName.DECODE_PARMS) ?: return 1
    require(!jpeg && params is COSDictionary && params !is COSStream)
    require(params.keySet().all { it in allowed })
    val predictor = params.integerOr(COSName.PREDICTOR, 1)
    require(predictor == 1 || predictor == TIFF || predictor in PNG_MIN..PNG_MAX)
    require(params.integerOr(COSName.BITS_PER_COMPONENT, BITS) == BITS)
    val columns = params.integerOr(COSName.COLUMNS, 1)
    val colors = params.integerOr(COSName.COLORS, 1)
    require(columns == width || (predictor == 1 && columns == 1))
    require(colors == channels || (predictor == 1 && colors == 1))
    return predictor
}

private fun COSDictionary.integerOr(key: COSName, default: Int): Int {
    if (!containsKey(key)) return default
    val value = getDictionaryObject(key)
    require(value is COSInteger && value.longValue() in 1..Int.MAX_VALUE.toLong())
    return value.intValue()
}

/** Decode exactly two rows' worth of samples at a time. Never inflate into an unbounded image buffer. */
internal class FlateRows(private val width: Int, private val channels: Int, private val predictor: Int) {
    private val row = ByteArray(width * channels)
    private val prior = ByteArray(row.size)
    private val colors = IntArray(width)

    fun decode(stream: COSStream, height: Int, checkActive: () -> Unit): Bitmap {
        val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var ready = false
        try {
            DataInputStream(InflaterInputStream(stream.createRawInputStream())).use { input ->
                repeat(height) { y ->
                    if (y % BATCH_ROWS == 0) checkActive()
                    readRow(input)
                    target.setPixels(colors, 0, width, 0, y, width, 1)
                }
                require(input.read() == -1)
            }
            ready = true
            return target
        } finally {
            colors.fill(0)
            row.fill(0)
            prior.fill(0)
            if (!ready) target.recycle()
        }
    }

    private fun readRow(input: DataInputStream) {
        val mode = when (predictor) {
            1 -> 0
            TIFF -> 1
            else -> input.readUnsignedByte().also { require(it in 0..PAETH) }
        }
        input.readFully(row)
        if (mode != 0) unfilter(mode)
        for (x in colors.indices) {
            val i = x * channels
            val red = row.sample(i)
            colors[x] = if (channels == 1) Color.rgb(red, red, red) else {
                Color.rgb(red, row.sample(i + 1), row.sample(i + 2))
            }
        }
        row.copyInto(prior)
    }

    private fun unfilter(mode: Int) {
        for (i in row.indices) {
            val left = row.sample(i - channels)
            val above = prior.sample(i)
            val offset = when (mode) {
                1 -> left
                2 -> above
                AVERAGE -> (left + above) / 2
                else -> paeth(left, above, prior.sample(i - channels))
            }
            row[i] = (row[i] + offset).toByte()
        }
    }
}

private fun ByteArray.sample(i: Int): Int = if (i < 0) 0 else this[i].toInt() and MASK

private fun paeth(left: Int, above: Int, corner: Int): Int {
    val prediction = left + above - corner
    val a = abs(prediction - left)
    val b = abs(prediction - above)
    val c = abs(prediction - corner)
    return when {
        a <= b && a <= c -> left
        b <= c -> above
        else -> corner
    }
}
