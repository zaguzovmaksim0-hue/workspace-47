package dev.junta.firmamobile.pdfcompress

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.RandomAccessRead
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import java.io.InputStream
import java.util.zip.InflaterInputStream

private const val STREAM_VERSION = 1.5f
private const val MEMBER_BUDGET = 4_000_000
private const val MAX_MEMBER_STREAM = 1_000_000
private const val XREF_FIELDS = 3
private const val MAX_WIDTH = 8

/** Reconcile byte-level markers with parsed structures; never silently drop an unindexed stream. */
internal class StreamNames {
    var objects = 0
        private set
    var xrefs = 0
        private set

    fun record(name: String?) {
        when (name) {
            "ObjStm" -> objects++
            "XRef" -> xrefs++
        }
    }
}

internal class ScanParser(source: RandomAccessRead, memory: ScratchFile) : PDFParser(source, memory) {
    private var remaining = MEMBER_BUDGET
    private val scratch by lazy { ByteArray(MAX_MEMBER_STREAM + 1) }

    override fun parseCOSStream(dictionary: COSDictionary): COSStream {
        val stream = super.parseCOSStream(dictionary)
        when (stream.getItem(COSName.TYPE)) {
            COSName.OBJ_STM -> inspectMembers(stream)
            COSName.XREF -> stream.requireBoundedIndex()
        }
        return stream
    }

    /** PDFBox loads reachable objects lazily. A full rewrite must also account for orphaned members. */
    fun requireIndexedStreams(markers: StreamNames, checkActive: () -> Unit) {
        val cos = getDocument()
        val table = cos.xrefTable
        require(table.size in 1..MAX_OBJECTS)
        if (!cos.isXRefStream) {
            require(markers.objects == 0 && markers.xrefs == 0 && table.values.all { it > 0 })
            return
        }
        require(cos.version >= STREAM_VERSION && markers.xrefs == 1)
        require(cos.trailer.getItem(COSName.TYPE) == COSName.XREF)
        val members = table.values.filter { it < 0 }.groupingBy { -it }.eachCount().toMutableMap()
        require(members.size == markers.objects)
        for ((key, offset) in table) {
            checkActive()
            if (offset == cos.startXref) continue // parsed by PDFBox as the trailer, not a second object
            val value = requireNotNull(parseObjectDynamically(key.number, key.generation, false))
            if (value is COSStream && value.getItem(COSName.TYPE) == COSName.OBJ_STM) {
                require(members.remove(key.number) == value.getInt(COSName.N))
            }
        }
        require(members.isEmpty())
    }

    /** Scan decoded names before the parser can discard a nested or unreferenced signature dictionary. */
    private fun inspectMembers(stream: COSStream) {
        require(stream.getInt(COSName.N) in 1..MAX_OBJECTS)
        require(!stream.containsKey(COSName.DECODE_PARMS))
        val filter = stream.structuralFilter()
        stream.createRawInputStream().use { raw ->
            val decoded = if (filter == null) raw else InflaterInputStream(raw)
            remaining -= decoded.use {
                it.inspectObjects(scratch, minOf(remaining, MAX_MEMBER_STREAM), stream.getInt(COSName.FIRST))
            }
        }
    }
}

private fun InputStream.inspectObjects(buffer: ByteArray, limit: Int, first: Int): Int {
    var size = 0
    try {
        while (size <= limit) {
            val count = read(buffer, size, limit + 1 - size)
            if (count == -1) break
            require(count > 0)
            size += count
        }
        require(size <= limit && first in 1 until size)
        buffer.requireUnsignedMembers(size)
        return size
    } finally {
        buffer.fill(0, 0, size)
    }
}

private fun COSStream.structuralFilter(): COSName? {
    if (!containsKey(COSName.FILTER)) return null
    require(singleEntry(COSName.FILTER) == COSName.FLATE_DECODE)
    return COSName.FLATE_DECODE
}

private fun COSStream.requireBoundedIndex() {
    require(!containsKey(COSName.PREV) && !containsKey(COSName.XREF_STM))
    require(getInt(COSName.SIZE) in 1..MAX_OBJECTS + 1)
    val widths = requireNotNull(getCOSArray(COSName.W))
    require(widths.size() == XREF_FIELDS)
    val row = (0 until XREF_FIELDS).sumOf { i -> widths.getInt(i).also { require(it in 0..MAX_WIDTH) } }
    require(row > 0)
    val filter = structuralFilter()
    if (containsKey(COSName.DECODE_PARMS)) {
        require(filter == COSName.FLATE_DECODE)
        predictorFor(row, 1, jpeg = false)
    }
}
