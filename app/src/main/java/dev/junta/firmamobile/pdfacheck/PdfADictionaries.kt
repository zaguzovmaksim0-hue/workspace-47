package dev.junta.firmamobile.pdfacheck

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import java.util.Collections
import java.util.IdentityHashMap

private const val MAX_REFERENCES = 120_000
private val prohibitedActions = setOf(
    "JavaScript", "Launch", "Sound", "Movie", "ResetForm", "ImportData", "Hide", "SetState", "NOP",
    "SetOCGState", "Rendition", "Trans", "GoTo3DView",
)

/** Visit reachable PDF objects by identity, not bytes in strings or an obsolete incremental revision. */
internal fun Preflight.checkDictionaries(root: COSDictionary) {
    val visited = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
    val queue = ArrayDeque<COSBase>()
    var budget = MAX_REFERENCES
    fun enqueue(value: COSBase?) {
        checkBudget(--budget >= 0)
        val obj = value ?: return
        if ((obj is COSDictionary || obj is COSArray) && visited.add(obj)) queue.addLast(obj)
    }
    enqueue(root)
    while (queue.isNotEmpty()) {
        when (val item = queue.removeFirst()) {
            is COSDictionary -> {
                inspectObject(item)
                item.keySet().forEach { enqueue(item.getDictionaryObject(it)) }
            }
            is COSArray -> item.entries().forEach(::enqueue)
        }
    }
    if (transparency && profile == PdfAProfile.A1B) issues += PdfAIssue.A1_TRANSPARENCY
}

private fun Preflight.inspectObject(item: COSDictionary) {
    val type = item.getNameAsString("Type")
    if (item.hasForbiddenAction(type, profile)) issues += PdfAIssue.FORBIDDEN_ACTION

    if (profile == PdfAProfile.A1B && type == "Metadata" && item.containsKey("Filter")) {
        issues += PdfAIssue.FILTERED_XMP
    }
    // ISO 19005-1 §6.4. ExtGState dictionaries can omit Type; consult the resource maps as well.
    if (item.hasTransparency(type, this)) transparency = true
    if (type == "Page" && item.hasTransparentAnnotation()) transparency = true
}

// ISO 19005-1 §6.6 and 19005-2 §§6.4–6.5. S doubles as a structure role outside action dictionaries.
private fun COSDictionary.hasForbiddenAction(type: String?, profile: PdfAProfile?): Boolean {
    val form = getNameAsString("Subtype") == "Widget" || containsKey("FT")
    // Page triggers are prohibited in A-2. For A-1 this is a stricter app policy, not a §6.6.2 finding.
    val noAdditional = type == "Catalog" || (type == "Page" && profile != null)
    return when {
        form -> containsKey("A") || containsKey("AA")
        noAdditional -> containsKey("AA")
        type != null && type != "Action" -> false
        else -> prohibitedSubtype(profile)
    }
}

private fun COSDictionary.prohibitedSubtype(profile: PdfAProfile?) = when (getNameAsString("S")) {
    "Named" -> getNameAsString("N") !in setOf("NextPage", "PrevPage", "FirstPage", "LastPage")
    "GoToE" -> profile == PdfAProfile.A1B
    in prohibitedActions -> true
    else -> false
}

private fun COSDictionary.hasTransparentAnnotation() =
    getDictionaryObject("Annots").entries().any { it is COSDictionary && it.getFloat("CA", 1f) != 1f }

private fun COSDictionary.hasTransparency(type: String?, result: Preflight): Boolean {
    val states = dict("ExtGState")
    val xObject = type == "XObject" || getNameAsString("Subtype") in setOf("Form", "Image")
    return when {
        type == "ExtGState" -> hasAlpha(result)
        type == "Annot" -> getFloat("CA", 1f) != 1f
        xObject && containsKey("SMask") -> true
        dict("Group")?.getNameAsString("S") == "Transparency" -> true
        else -> states?.keySet()?.any { states.dict(it.name)?.hasAlpha(result) == true } == true
    }
}

private const val MAX_BLEND_CHOICES = 128

private fun COSDictionary.hasAlpha(result: Preflight): Boolean {
    val mode = getDictionaryObject("BM")
    if (mode is COSArray) checkBudget(mode.size() <= MAX_BLEND_CHOICES)
    // ISO 32000-1 §11.6.3: use the first recognized entry in a fallback array (default Normal).
    val blending = when {
        mode == null -> false
        mode is COSName -> mode != COSName.NORMAL && mode != COSName.COMPATIBLE
        mode is COSArray && mode.size() > 0 && mode.entries().all { it is COSName } ->
            BlendMode.getInstance(mode) != BlendMode.NORMAL
        else -> {
            result.gaps += PdfAGap.CONTENT
            false
        }
    }
    return blending || getFloat("ca", 1f) != 1f || getFloat("CA", 1f) != 1f ||
        (containsKey("SMask") && getNameAsString("SMask") != "None")
}

private const val MAX_ICC = 4_000_000
private const val ICC_HEADER_AND_COUNT = 132
private const val ICC_VERSION = 8
private const val ICC_CLASS = 12
private const val ICC_CHANNELS = 16
private const val ICC_SIGNATURE = 36
private const val ICC_FOURCC = 4
private const val ICC_MAJOR_A2 = 4
private const val MAX_INTENTS = 16

/** A PDF/A intent, if supplied, needs an actual ICC stream. No blanket ban on an absent intent. */
internal fun Preflight.checkOutputIntent(catalog: COSDictionary) {
    val intents = catalog.getDictionaryObject("OutputIntents") ?: return
    require(intents is COSArray)
    var profileStream: COSStream? = null
    checkBudget(intents.size() <= MAX_INTENTS)
    for (entry in intents.entries()) {
        require(entry is COSDictionary)
        val stream = entry.dict("DestOutputProfile") as? COSStream
        if (stream != null) {
            if (profileStream != null && profileStream !== stream) issues += PdfAIssue.OUTPUT_PROFILE
            profileStream = stream
        }
        if (entry.getNameAsString("S") == "GTS_PDFA1") checkIntent(stream)
    }
}

private fun Preflight.checkIntent(stream: COSStream?) {
    if (stream == null) {
        issues += PdfAIssue.OUTPUT_PROFILE
    } else if (outputColorSpace == null) {
        outputColorSpace = iccColorSpace(streams.bytes(stream, MAX_ICC))
        if (outputColorSpace == null) issues += PdfAIssue.OUTPUT_PROFILE
    }
}

private fun Preflight.iccColorSpace(bytes: ByteArray): String? {
    if (bytes.size < ICC_HEADER_AND_COUNT || java.nio.ByteBuffer.wrap(bytes).int != bytes.size) return null
    fun tag(start: Int) = String(bytes, start, ICC_FOURCC, Charsets.US_ASCII)
    val maxVersion = if (profile == PdfAProfile.A1B) 2 else ICC_MAJOR_A2
    val plausible = bytes[ICC_VERSION].toInt() in 1..maxVersion &&
        tag(ICC_SIGNATURE) == "acsp" && tag(ICC_CLASS) in setOf("mntr", "prtr")
    return tag(ICC_CHANNELS).takeIf { plausible && it in setOf("RGB ", "CMYK", "GRAY") }
}
