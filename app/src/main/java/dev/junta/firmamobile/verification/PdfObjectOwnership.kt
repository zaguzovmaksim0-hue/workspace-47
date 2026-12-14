package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Determine ownership independently in each revision. The page tree includes inherited resources,
 * nested forms, annotation appearances, streams and indirect arrays, not just leaf page dictionaries.
 * Never use a partial traversal as proof that an object belongs exclusively to validation evidence.
 */
internal object PdfObjectOwnership {
    private const val MAX_NODES = 20_000
    private val evidenceKeys = setOf("Certs", "OCSPs", "CRLs", "VRI")

    fun display(catalog: COSDictionary): Set<Long> =
        reachable(listOfNotNull(catalog.getItem(COSName.PAGES)))

    fun evidence(catalog: COSDictionary): Set<Long> {
        val root = catalog.getItem(COSName.getPDFName("DSS"))
        val dictionary = when (root) {
            is COSObject -> root.`object` as? COSDictionary
            is COSDictionary -> root
            else -> null
        } ?: return emptySet()
        val children = evidenceKeys.mapNotNull { dictionary.getItem(COSName.getPDFName(it)) }
        val descendants = reachable(children)
        return if (root is COSObject) descendants + root.objectNumber else descendants
    }

    private fun reachable(roots: List<COSBase>): Set<Long> {
        val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        val pending = ArrayDeque<COSBase>()
        val numbers = mutableSetOf<Long>()

        fun enqueue(node: COSBase?) {
            if (node !is COSObject && node !is COSDictionary && node !is COSArray) return
            if (visited.add(node)) {
                require(visited.size <= MAX_NODES) { "PDF object graph limit exceeded" }
                pending.addLast(node)
            }
        }

        roots.forEach(::enqueue)
        while (pending.isNotEmpty()) {
            when (val node = pending.removeFirst()) {
                is COSObject -> {
                    numbers.add(node.objectNumber)
                    enqueue(node.`object`)
                }
                is COSDictionary -> node.keySet().forEach { enqueue(node.getItem(it)) }
                is COSArray -> for (index in 0 until node.size()) enqueue(node.get(index))
            }
        }
        return numbers
    }
}
