package dev.junta.firmamobile.pdfacheck

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream

internal fun COSDictionary.dict(name: String): COSDictionary? = getDictionaryObject(name) as? COSDictionary

internal fun COSBase?.entries(): Sequence<COSBase?> = when (this) {
    null -> emptySequence()
    is COSArray -> (0 until size()).asSequence().map(::getObject)
    else -> sequenceOf(this)
}

/**
 * Limit expanded content at the source. COSStream.createInputStream can fully decode a filter chain
 * before the caller gets to enforce a limit. Do not ask PDFBox to render images or fetch external files.
 */
internal class StreamBudget {
    private var remaining = TOTAL_BYTES
    private var openings = MAX_STREAMS

    fun bytes(stream: COSStream, max: Int): ByteArray {
        checkBudget(--openings >= 0)
        val flate = compression(stream)
        return stream.createRawInputStream().use { raw ->
            if (flate) InflaterInputStream(raw).use { read(it, max) } else read(raw, max)
        }
    }

    private fun compression(stream: COSStream): Boolean {
        val filter = stream.filters
        val name = if (filter is COSArray && filter.size() == 1) filter.getObject(0) else filter
        val unsupported = name != null && name != COSName.FLATE_DECODE
        if (unsupported || stream.containsKey("F") || stream.getDictionaryObject("DecodeParms") != null) {
            throw PreflightStop(PdfAGap.UNSUPPORTED_FILTER)
        }
        return name != null
    }

    private fun read(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = input.read(buffer)
        while (count >= 0) {
            checkBudget(count > 0 && count <= remaining && count <= max - out.size())
            remaining -= count
            out.write(buffer, 0, count)
            count = input.read(buffer)
        }
        return out.toByteArray()
    }

    private companion object {
        const val TOTAL_BYTES = 16_000_000
        const val MAX_STREAMS = 2_048
    }
}
