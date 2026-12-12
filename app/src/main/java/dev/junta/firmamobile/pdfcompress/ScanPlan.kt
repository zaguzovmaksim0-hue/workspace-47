package dev.junta.firmamobile.pdfcompress

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.security.MessageDigest
import java.util.Collections
import java.util.IdentityHashMap

private const val PAGE_LIMIT = 48
private const val MAX_POINTS = 3_000f
private const val MAX_COORDINATE = 100_000f
private const val STREAM_LIMIT = 128
private const val TOTAL_CONTENT = 16_000_000L
private const val TOTAL_PIXELS = 48_000_000L
private const val MAX_IMAGES = 64

/** Immutable proofs used to check a full save did not change page order, geometry or drawing commands. */
internal data class ScanPage(
    val rotation: Int,
    val media: List<Float>,
    val crop: List<Float>,
    val content: List<List<Byte>>,
    val bindings: List<Pair<String, Int>>,
)

internal data class ScanReceipt(val pages: List<ScanPage>, val images: List<List<Byte>>)

internal class ScanPlan(private val pages: List<ScanPage>, val scans: List<ScanImage>) {
    fun receipt(): ScanReceipt = ScanReceipt(pages, scans.map { it.stream.digest() })
}

internal fun PDDocument.scanPlan(): ScanPlan {
    val count = numberOfPages
    require(count in 1..PAGE_LIMIT)
    val seen = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    val images = mutableListOf<ScanImage>()
    val budget = DrawingBudget()
    val pages = List(count) { index ->
        val page = getPage(index)
        require(seen.add(page.cosObject))
        require(!page.cosObject.containsKey(COSName.ANNOTS) && page.userUnit == 1f)
        val media = page.mediaBox
        val names = page.collectImages(images, maxOf(media.width, media.height))
        ScanPage(page.rotation, media.bounds(), page.cropBox.bounds(), budget.digests(page), names)
    }
    require(images.sumOf { it.pixelCount } <= TOTAL_PIXELS)
    return ScanPlan(pages, images)
}

private fun PDRectangle.bounds(): List<Float> {
    require(width in 1f..MAX_POINTS && height in 1f..MAX_POINTS)
    return listOf(lowerLeftX, lowerLeftY, upperRightX, upperRightY).also {
        require(it.all { coordinate -> coordinate in -MAX_COORDINATE..MAX_COORDINATE })
    }
}

private fun PDPage.collectImages(images: MutableList<ScanImage>, extent: Float): List<Pair<String, Int>> {
    val dictionary = resources?.cosObject?.getDictionaryObject(COSName.XOBJECT) ?: return emptyList()
    require(dictionary is COSDictionary && dictionary.size() <= MAX_IMAGES)
    return dictionary.keySet().sortedBy { it.name }.map { name ->
        val stream = dictionary.getDictionaryObject(name)
        require(stream is COSStream && stream.getDictionaryObject(COSName.SUBTYPE) == COSName.IMAGE)
        val slot = images.indexOfFirst { it.stream === stream }
        if (slot < 0) {
            require(images.size < MAX_IMAGES)
            images.add(ScanImage(stream, extent))
            name.name to images.lastIndex
        } else {
            // A shared image must keep enough pixels for the largest page that references it.
            val existing = images[slot]
            existing.pagePoints = maxOf(existing.pagePoints, extent)
            name.name to slot
        }
    }
}

private class DrawingBudget {
    private var bytes = TOTAL_CONTENT
    private var streams = STREAM_LIMIT

    fun digests(page: PDPage): List<List<Byte>> = page.contentStreams.asSequence().map { content ->
        require(--streams >= 0)
        val stream = content.cosObject
        require(stream.length in 0..bytes)
        bytes -= stream.length
        stream.digest()
    }.toList()
}

private fun COSStream.digest(): List<Byte> {
    val hash = MessageDigest.getInstance("SHA-256")
    createRawInputStream().use { input ->
        val block = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = length
        try {
            var n = input.read(block)
            while (n > 0) {
                remaining -= n
                hash.update(block, 0, n)
                n = input.read(block)
            }
            require(n == -1 && remaining == 0L)
        } finally {
            block.fill(0)
        }
    }
    return hash.digest().toList()
}
