package dev.junta.firmamobile.acroform

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import java.util.Collections
import java.util.IdentityHashMap

private const val MAX_FIELDS = 512
private const val MAX_DEPTH = 16
private const val MAX_NODES = 2048
private const val MAX_LABEL = 512
private const val MAX_TEXT_BYTES = MAX_LABEL * 2 + 2
private const val READ_ONLY = 1
private const val REQUIRED = 2
private const val MAX_FLAGS = 0xffff_ffffL

/** ISO 32000-1 §12.7.3: only terminal fields are controls. Their widget annotations are not more fields. */
internal class AcroFieldTree {
    private val seen = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    private val fields = mutableListOf<FormField>()
    private val controls = AcroControls()

    fun inspect(roots: COSArray): FormInspection.Preview {
        children(roots, null).forEach { visit(FieldPath(it, null), 1) }
        return FormInspection.Preview(Collections.unmodifiableList(fields))
    }

    private fun visit(path: FieldPath, depth: Int) {
        if (depth > MAX_DEPTH) throw FormLimit()
        val kids = path.field.getDictionaryObject(COSName.KIDS)
        val descendants = if (kids == null) emptyList() else children(kids as COSArray, path.field)
        val groupType = path.inherited(COSName.FT)
        val widgetCount = descendants.count { it.isWidgetOnly(groupType) }
        if (widgetCount == descendants.size) {
            if (fields.size >= MAX_FIELDS) throw FormLimit()
            fields.add(preview(path, descendants))
        } else {
            require(widgetCount == 0)
            descendants.forEach { visit(FieldPath(it, path), depth + 1) }
        }
    }

    private fun children(array: COSArray, parent: COSDictionary?): List<COSDictionary> {
        if (array.size() > MAX_NODES - seen.size) throw FormLimit()
        return List(array.size()) { index ->
            val node = requireNotNull(array.getObject(index)).asDictionary()
            // Walk only down /Kids. Shared nodes and cycles cannot yield an unambiguous field path.
            require(seen.add(node))
            val declared = node.getDictionaryObject(COSName.PARENT)
            require(declared == null || declared === parent)
            node
        }
    }

    private fun preview(path: FieldPath, widgets: List<COSDictionary>): FormField {
        val flags = path.flags()
        return FormField(
            name = path.name,
            label = path.field.getDictionaryObject(COSName.TU)?.displayText(),
            required = flags and REQUIRED != 0,
            readOnly = flags and READ_ONLY != 0,
            control = controls.describe(path, flags, widgets),
        )
    }

    private fun COSDictionary.isWidgetOnly(groupType: COSBase?): Boolean {
        val widget = getDictionaryObject(COSName.SUBTYPE) == COSName.WIDGET
        if (!widget || containsKey(COSName.T) || containsKey(COSName.KIDS)) {
            return false
        }
        // Some producers repeat the field type on each unnamed widget in a single group.
        val ownType = getDictionaryObject(COSName.FT)
        return ownType == null || ownType is COSName && ownType == groupType
    }
}

internal class FieldPath(val field: COSDictionary, private val parent: FieldPath?) {
    val name: String = listOfNotNull(parent?.name, field.getDictionaryObject(COSName.T)?.displayText())
        .filter { it.isNotEmpty() }.joinToString(".").boundedLabel()

    fun inherited(key: COSName): COSBase? = field.getDictionaryObject(key) ?: parent?.inherited(key)

    fun flags(): Int {
        val raw = inherited(COSName.FF) ?: return 0
        require(raw is COSInteger && raw.longValue() in 0L..MAX_FLAGS)
        return raw.longValue().toInt()
    }
}

internal fun COSBase.asDictionary(): COSDictionary {
    require(this is COSDictionary && this !is COSStream)
    return this
}

internal fun COSBase.displayText(): String {
    require(this is COSString)
    if (bytes.size > MAX_TEXT_BYTES) throw FormLimit()
    return string.boundedLabel()
}

internal fun String.boundedLabel(): String {
    if (length > MAX_LABEL) throw FormLimit()
    return buildString {
        for (char in this@boundedLabel) {
            append(if (char.isISOControl() || char.category == CharCategory.FORMAT) ' ' else char)
        }
    }.trim()
}
