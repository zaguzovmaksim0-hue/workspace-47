package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import java.security.MessageDigest
import java.util.IdentityHashMap

/** Compare old annotation order, prior field widget geometry, page and appearance across reloads. */
internal object NativePadesWidgetHistory {
    private const val MAX_NODES = 20_000
    private const val MAX_DEPTH = 48
    private const val MAX_STREAM_BYTES = 16 * 1024 * 1024
    private val navigationKeys = setOf(COSName.P, COSName.PARENT, COSName.V)
    data class Snapshot(val annotations: List<List<String>>, val fields: Map<String, List<String>>)

    fun capture(document: PDDocument, except: PDSignature? = null): Snapshot {
        val excluded = document.signatureFields
            .filter { except != null && it.signature?.cosObject === except.cosObject }
            .flatMap { it.widgets }.map { it.cosObject }
        val pages = document.pages.map { it.cosObject }
        val annotations = document.pages.map { page ->
            val raw = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
            if (raw == null) emptyList() else (0 until raw.size()).mapNotNull { index ->
                val value = raw.getObject(index)
                if (excluded.any { it === value }) null
                else annotationFingerprint(raw.get(index), value)
            }
        }
        val fields = document.signatureFields.filter { except == null || it.signature?.cosObject !== except.cosObject }
            .associate { field ->
                field.fullyQualifiedName to field.widgets.map { widget ->
                    val index = pages.indexOfFirst { it === widget.page?.cosObject }
                    "$index:" + fingerprint(widget.cosObject)
                }
            }
        return Snapshot(annotations, fields)
    }

    private fun annotationFingerprint(raw: COSBase?, value: COSBase?): String {
        val reference = if (raw is COSObject) raw.objectNumber.toString() + ":" + raw.generationNumber else "direct"
        return "$reference:" + fingerprint(value)
    }

    fun fingerprint(base: COSBase?): String = Digest().apply { visit(base, 0) }.finish()

    private class Digest {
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
                    is COSDictionary -> dictionary(value, depth)
                    is COSArray -> {
                        token("array:" + value.size())
                        for (index in 0 until value.size()) visit(value.get(index), depth + 1)
                    }
                    else -> token(value.toString())
                }
            } finally { active.remove(value) }
        }

        private fun dictionary(value: COSDictionary, depth: Int) {
            token("dict")
            val keys = value.keySet().filterNot { depth == 0 && it in navigationKeys }.sortedBy { it.name }
            for (key in keys) {
                token(key.name)
                visit(value.getItem(key), depth + 1)
            }
            if (value is COSStream) {
                val bytes = value.createRawInputStream().use { it.readBytes() }
                require(bytes.size <= MAX_STREAM_BYTES)
                token(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
            }
            token("end")
        }
    }
}
