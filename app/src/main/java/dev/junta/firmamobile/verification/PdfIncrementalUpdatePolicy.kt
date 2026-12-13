package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSBoolean
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativePdfPriorSignature
import java.security.MessageDigest
import java.util.Collections
import java.util.IdentityHashMap

private const val MAX_COS_DEPTH = 32
private const val MAX_COS_NODES = 20_000
private const val MAX_MEMORY_BYTES = 16_777_216L
private const val RECT_COORDINATE_COUNT = 4
private const val STREAM_HASH_BUFFER_BYTES = 8_192
private val ALLOWED_DSS_KEYS = setOf("Certs", "OCSPs", "CRLs", "VRI")

@Suppress("LongParameterList")
internal class PdfDocSnapshot(
    val pageCount: Int,
    val catalogObjNum: Long?,
    val catalogNonDssAcroHash: ByteArray,
    val acroFormNonFieldsHash: ByteArray?,
    val acroFormFieldObjNums: List<Long?>,
    val infoHash: ByteArray,
    val dssObjNums: Set<Long>,
    val pageObjNums: Set<Long>,
    val docTimestampObjNums: Set<Long>,
    val docTimestampWidgetObjNums: Set<Long>,
    val objectHashes: Map<Long, ByteArray>,
)

@Suppress("TooManyFunctions")
internal object PdfIncrementalUpdatePolicy {
    fun captureSnapshot(
        doc: PDDocument,
        allowedTsRanges: Set<List<Int>>,
    ): PdfDocSnapshot {
        val catalog = doc.documentCatalog.cosObject
        val catalogObjNum = doc.document.objects.firstOrNull { it.`object` === catalog }?.objectNumber
        val acroForm = catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        val dssObjNums = collectDssObjNums(catalog.getItem(COSName.getPDFName("DSS")))
        val pageObjNums = doc.pages.mapNotNull { page ->
            doc.document.objects.firstOrNull { it.`object` === page.cosObject }?.objectNumber
        }.toSet()
        val tsObjNums = collectDocTimestampObjNums(doc, allowedTsRanges)
        val widgetObjNums = collectTimestampWidgetObjNums(doc, tsObjNums)
        val objectHashes = doc.document.objects.associate { obj ->
            obj.objectNumber to hashCos(obj.`object`)
        }
        return PdfDocSnapshot(
            pageCount = doc.numberOfPages,
            catalogObjNum = catalogObjNum,
            catalogNonDssAcroHash = hashDictExcluding(catalog, setOf("DSS", "AcroForm")),
            acroFormNonFieldsHash = acroForm?.let { hashDictExcluding(it, setOf("Fields", "SigFlags")) },
            acroFormFieldObjNums = extractFieldRefs(acroForm),
            infoHash = hashCos(doc.documentInformation.cosObject),
            dssObjNums = dssObjNums,
            pageObjNums = pageObjNums,
            docTimestampObjNums = tsObjNums,
            docTimestampWidgetObjNums = widgetObjNums,
            objectHashes = objectHashes,
        )
    }

    @Suppress("NestedBlockDepth", "ReturnCount")
    fun verifyTimestampIncrements(
        pdf: ByteArray,
        history: List<NativePdfPriorSignature>,
        finalSnapshot: PdfDocSnapshot,
    ): Boolean {
        val tsRanges = history.filter { it.documentTimestamp }.map { it.range }.toSet()
        if (tsRanges.isEmpty()) return true
        val memory = MemoryUsageSetting.setupMainMemoryOnly(MAX_MEMORY_BYTES)
        var previousSnapshot: PdfDocSnapshot? = null
        var previousEnd = -1
        for (index in history.indices) {
            if (!history[index].documentTimestamp) {
                previousSnapshot = null
                previousEnd = -1
                continue
            }
            val baseEnd = history.getOrNull(index - 1)?.revisionEnd ?: return false
            val targetEnd = history[index].revisionEnd
            val baseSnapshot = if (previousSnapshot != null && previousEnd == baseEnd) {
                previousSnapshot
            } else {
                val basePrefix = pdf.copyOf(baseEnd)
                try {
                    PDDocument.load(basePrefix, "", null, null, memory).use {
                        captureSnapshot(it, tsRanges)
                    }
                } finally {
                    basePrefix.fill(0)
                }
            }
            val targetSnapshot = if (targetEnd == pdf.size) {
                finalSnapshot
            } else {
                val targetPrefix = pdf.copyOf(targetEnd)
                try {
                    PDDocument.load(targetPrefix, "", null, null, memory).use {
                        captureSnapshot(it, tsRanges)
                    }
                } finally {
                    targetPrefix.fill(0)
                }
            }
            if (!isAllowedDssAndTimestampUpdate(baseSnapshot, targetSnapshot)) return false
            previousSnapshot = targetSnapshot
            previousEnd = targetEnd
        }
        return true
    }

    @Suppress("ReturnCount")
    internal fun isAllowedDssAndTimestampUpdate(base: PdfDocSnapshot, target: PdfDocSnapshot): Boolean {
        if (base.pageCount != target.pageCount) return false
        if (!MessageDigest.isEqual(base.infoHash, target.infoHash)) return false
        if (!MessageDigest.isEqual(base.catalogNonDssAcroHash, target.catalogNonDssAcroHash)) return false
        if (!acroFormMatches(base, target)) return false
        val baseNonDss = base.objectHashes.keys - base.dssObjNums
        if (target.dssObjNums.any { it in baseNonDss }) return false
        val newObjects = target.objectHashes.keys - base.objectHashes.keys
        val allowedNew = target.dssObjNums + target.docTimestampObjNums + target.docTimestampWidgetObjNums
        if (!allowedNew.containsAll(newObjects)) return false
        return existingObjectsMatch(base, target)
    }

    @Suppress("ReturnCount")
    private fun acroFormMatches(base: PdfDocSnapshot, target: PdfDocSnapshot): Boolean {
        if (base.acroFormNonFieldsHash != null) {
            val targetHash = target.acroFormNonFieldsHash ?: return false
            if (!MessageDigest.isEqual(base.acroFormNonFieldsHash, targetHash)) return false
        }
        val baseSize = base.acroFormFieldObjNums.size
        if (target.acroFormFieldObjNums.size < baseSize) return false
        if (target.acroFormFieldObjNums.take(baseSize) != base.acroFormFieldObjNums) return false
        return target.acroFormFieldObjNums.drop(baseSize).all {
            it != null && it in target.docTimestampWidgetObjNums
        }
    }

    private fun existingObjectsMatch(base: PdfDocSnapshot, target: PdfDocSnapshot): Boolean =
        base.objectHashes.all { (objNum, baseHash) ->
            when {
                objNum == target.catalogObjNum -> true
                objNum in base.dssObjNums && objNum !in base.pageObjNums ->
                    objNum !in target.objectHashes ||
                        objNum in target.dssObjNums ||
                        MessageDigest.isEqual(baseHash, target.objectHashes.getValue(objNum))
                objNum !in target.objectHashes -> false
                else -> MessageDigest.isEqual(baseHash, target.objectHashes.getValue(objNum))
            }
        }

    private fun collectDocTimestampObjNums(
        doc: PDDocument,
        allowedTsRanges: Set<List<Int>>,
    ): Set<Long> {
        val result = mutableSetOf<Long>()
        for (obj in doc.document.objects) {
            val dict = obj.`object` as? COSDictionary ?: continue
            if (dict.getNameAsString(COSName.TYPE) == "DocTimeStamp" &&
                dict.getNameAsString(COSName.SUB_FILTER) == "ETSI.RFC3161"
            ) {
                val range = (dict.getDictionaryObject(COSName.BYTERANGE) as? COSArray)
                    ?.mapNotNull { (it as? COSInteger)?.intValue() }
                if (range != null && range in allowedTsRanges) {
                    result.add(obj.objectNumber)
                }
            }
        }
        return result
    }

    private fun collectTimestampWidgetObjNums(doc: PDDocument, tsObjNums: Set<Long>): Set<Long> {
        val result = mutableSetOf<Long>()
        for (obj in doc.document.objects) {
            val dict = obj.`object` as? COSDictionary ?: continue
            if (isTimestampWidget(dict, tsObjNums)) {
                result.add(obj.objectNumber)
            }
        }
        return result
    }

    @Suppress("ReturnCount")
    private fun isTimestampWidget(dict: COSDictionary, tsObjNums: Set<Long>): Boolean {
        if (dict.getNameAsString(COSName.TYPE) != "Annot" ||
            dict.getNameAsString(COSName.SUBTYPE) != "Widget" ||
            dict.getNameAsString(COSName.FT) != "Sig"
        ) {
            return false
        }
        if (dict.containsKey(COSName.AP)) return false
        val valueRef = dict.getItem(COSName.V) as? COSObject ?: return false
        if (valueRef.objectNumber !in tsObjNums) return false
        val rect = dict.getDictionaryObject(COSName.RECT) as? COSArray ?: return false
        return rect.size() == RECT_COORDINATE_COUNT && (0 until RECT_COORDINATE_COUNT).all { idx ->
            (rect.getObject(idx) as? COSInteger)?.intValue() == 0 ||
                (rect.getObject(idx) as? COSFloat)?.floatValue() == 0f
        }
    }

    private fun extractFieldRefs(acroForm: COSDictionary?): List<Long?> {
        val fields = acroForm?.getDictionaryObject(COSName.FIELDS) as? COSArray ?: return emptyList()
        return (0 until fields.size()).map { idx -> (fields.get(idx) as? COSObject)?.objectNumber }
    }

    private fun collectDssObjNums(root: COSBase?): Set<Long> {
        if (root == null) return emptySet()
        val objNums = mutableSetOf<Long>()
        val dict = when (root) {
            is COSObject -> {
                objNums.add(root.objectNumber)
                root.`object` as? COSDictionary
            }
            is COSDictionary -> root
            else -> null
        } ?: return objNums
        for (keyName in ALLOWED_DSS_KEYS) {
            val child = dict.getItem(COSName.getPDFName(keyName)) ?: continue
            objNums.addAll(collectReachableObjNums(child))
        }
        return objNums
    }

    private fun collectReachableObjNums(root: COSBase?): Set<Long> {
        if (root == null) return emptySet()
        val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        val objNums = mutableSetOf<Long>()
        val queue = ArrayDeque<COSBase>()
        queue.add(root)
        while (queue.isNotEmpty() && visited.size < MAX_COS_NODES) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            when (current) {
                is COSObject -> {
                    objNums.add(current.objectNumber)
                    current.`object`?.let(queue::add)
                }
                is COSDictionary -> current.keySet().forEach { key ->
                    current.getItem(key)?.let(queue::add)
                }
                is COSArray -> for (idx in 0 until current.size()) {
                    current.get(idx)?.let(queue::add)
                }
            }
        }
        return objNums
    }

    private fun hashDictExcluding(dict: COSDictionary, excluded: Set<String>): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        hashDictionary(dict, excluded, digest, visited, 0)
        return digest.digest()
    }

    private fun hashCos(base: COSBase?): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        hashNode(base, digest, visited, 0)
        return digest.digest()
    }

    private fun hashDictionary(
        dict: COSDictionary,
        excluded: Set<String>,
        digest: MessageDigest,
        visited: MutableSet<COSBase>,
        depth: Int,
    ) {
        digest.update("DICT:".toByteArray())
        val keys = dict.keySet().filter { it.name !in excluded }.sortedBy { it.name }
        for (key in keys) {
            digest.update(key.name.toByteArray())
            digest.update('='.code.toByte())
            hashNode(dict.getItem(key), digest, visited, depth + 1)
        }
    }

    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    private fun hashNode(
        base: COSBase?,
        digest: MessageDigest,
        visited: MutableSet<COSBase>,
        depth: Int,
    ) {
        require(depth <= MAX_COS_DEPTH) { "PDF COS depth exceeded" }
        when (base) {
            null, is COSNull -> digest.update("NULL;".toByteArray())
            is COSObject -> digest.update("REF:${base.objectNumber}:${base.generationNumber};".toByteArray())
            is COSName -> digest.update("NAME:${base.name};".toByteArray())
            is COSString -> {
                digest.update("STR:".toByteArray())
                digest.update(base.bytes)
            }
            is COSInteger -> digest.update("INT:${base.longValue()};".toByteArray())
            is COSFloat -> digest.update("FLT:${base.floatValue()};".toByteArray())
            is COSBoolean -> digest.update("BOOL:${base.value};".toByteArray())
            is COSStream -> {
                require(visited.add(base)) { "Cyclic COSStream" }
                hashDictionary(base, emptySet(), digest, visited, depth + 1)
                base.createRawInputStream().use { stream ->
                    digest.update("STREAM:".toByteArray())
                    val buffer = ByteArray(STREAM_HASH_BUFFER_BYTES)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
            }
            is COSDictionary -> {
                require(visited.add(base)) { "Cyclic COSDictionary" }
                hashDictionary(base, emptySet(), digest, visited, depth + 1)
            }
            is COSArray -> {
                require(visited.add(base)) { "Cyclic COSArray" }
                digest.update("ARR:${base.size()}:".toByteArray())
                for (idx in 0 until base.size()) {
                    hashNode(base.get(idx), digest, visited, depth + 1)
                }
            }
            else -> digest.update("OTHER:${base.javaClass.name};".toByteArray())
        }
    }
}
