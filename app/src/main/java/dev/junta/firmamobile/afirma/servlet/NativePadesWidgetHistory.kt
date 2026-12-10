package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import java.io.InputStream
import java.security.MessageDigest
import java.util.IdentityHashMap

/** Compare old annotation order, prior field widget geometry, page and appearance across reloads. */
internal object NativePadesWidgetHistory {
    private const val MAX_NODES = 20_000
    private const val MAX_DEPTH = 48
    private const val MAX_STREAM_BYTES = 16 * 1024 * 1024
    private const val STREAM_BUFFER_BYTES = 8 * 1024
    private val navigationKeys = setOf(COSName.P, COSName.PARENT, COSName.V)
    data class Snapshot(val annotations: List<List<String>>, val fields: Map<String, List<String>>)

    fun capture(document: PDDocument, except: PDSignature? = null): Snapshot {
        val excluded = document.signatureFields
            .filter { except != null && it.signature?.cosObject === except.cosObject }
            .flatMap { it.widgets }.map { it.cosObject }
        val pages = document.pages.map { it.cosObject }
        val identities = pageIdentities(pages)
        val annotations = document.pages.map { page ->
            val raw = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
            if (raw == null) emptyList() else (0 until raw.size()).mapNotNull { index ->
                val value = raw.getObject(index)
                if (excluded.any { it === value }) null
                else annotationFingerprint(raw.get(index), value, identities)
            }
        }
        val fields = document.signatureFields.filter { except == null || it.signature?.cosObject !== except.cosObject }
            .associate { field ->
                field.fullyQualifiedName to field.widgets.map { widget ->
                    val index = pages.indexOfFirst { it === widget.page?.cosObject }
                    "$index:" + fingerprint(widget.cosObject, identities)
                }
            }
        return Snapshot(annotations, fields)
    }

    // A destination identifies a page, not the mutable graph hanging off that page.
    // Page-tree ancestors are identified by their first descendant and distance from it.
    private fun pageIdentities(pages: List<COSDictionary>): Map<COSDictionary, String> {
        val identities = IdentityHashMap<COSDictionary, String>()
        pages.forEachIndexed { index, page -> identities[page] = "page:$index" }
        pages.forEachIndexed { index, page ->
            var parent = page.getDictionaryObject(COSName.PARENT) as? COSDictionary
            var level = 1
            while (parent != null && parent.getDictionaryObject(COSName.TYPE) == COSName.PAGES &&
                !identities.containsKey(parent)) {
                identities[parent] = "page-tree:$index:$level"
                parent = parent.getDictionaryObject(COSName.PARENT) as? COSDictionary
                level++
            }
        }
        return identities
    }

    private fun annotationFingerprint(raw: COSBase?, value: COSBase?,
        identities: Map<COSDictionary, String>): String {
        val reference = if (raw is COSObject) raw.objectNumber.toString() + ":" + raw.generationNumber else "direct"
        return "$reference:" + fingerprint(value, identities)
    }

    fun fingerprint(base: COSBase?): String = fingerprint(base, null)

    internal fun hashBoundedStream(input: InputStream, maxBytes: Int = MAX_STREAM_BYTES): String {
        require(maxBytes >= 0)
        val streamHash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) {
                total += read
                require(total <= maxBytes)
                streamHash.update(buffer, 0, read)
            }
        }
        return streamHash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fingerprint(base: COSBase?, identities: Map<COSDictionary, String>?): String =
        Digest(identities).apply { visit(base, 0) }.finish()

    private class Digest(private val identities: Map<COSDictionary, String>?) {
        private val hash = MessageDigest.getInstance("SHA-256")
        private val active = IdentityHashMap<COSBase, Boolean>()
        private var nodes = 0

        fun finish() = hash.digest().joinToString("") { "%02x".format(it) }

        private fun token(value: String) {
            hash.update(value.length.toString().toByteArray())
            hash.update(0.toByte())
            hash.update(value.toByteArray())
        }

        fun visit(base: COSBase?, depth: Int) {
            require(++nodes <= MAX_NODES && depth <= MAX_DEPTH)
            val value = if (base is COSObject) base.getObject() else base
            if (value == null) {
                token("null")
                return
            }
            if (active.put(value, true) != null) {
                token("cycle")
                return
            }
            try {
                when (value) {
                    is COSDictionary -> visitDictionary(base, value, depth)
                    is COSArray -> {
                        token("array:" + value.size())
                        for (index in 0 until value.size()) visit(value.get(index), depth + 1)
                    }
                    else -> token(value.toString())
                }
            } finally { active.remove(value) }
        }

        private fun visitDictionary(base: COSBase?, value: COSDictionary, depth: Int) {
            val identity = identities?.get(value)
            val type = value.getDictionaryObject(COSName.TYPE)
            when {
                identity != null -> token(identity)
                identities != null && (type == COSName.PAGE || type == COSName.PAGES) -> {
                    // Orphaned page/tree references have no page index. Retain the indirect
                    // identity, or hash only the non-navigation entries of a direct orphan.
                    token("orphan:$type")
                    if (base is COSObject) token("${base.objectNumber}:${base.generationNumber}")
                    else dictionary(value, depth, setOf(COSName.ANNOTS, COSName.PARENT, COSName.KIDS))
                }
                else -> dictionary(value, depth)
            }
        }

        private fun dictionary(value: COSDictionary, depth: Int, excluded: Set<COSName> = emptySet()) {
            token("dict")
            val keys = value.keySet()
                .filterNot { it in excluded || depth == 0 && it in navigationKeys }.sortedBy { it.name }
            for (key in keys) {
                token(key.name)
                visit(value.getItem(key), depth + 1)
            }
            if (value is COSStream) {
                value.createRawInputStream().use { token(hashBoundedStream(it)) }
            }
            token("end")
        }
    }
}
