package dev.junta.firmamobile.pdfacheck

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import java.util.Collections
import java.util.IdentityHashMap

private const val MAX_PAGES = 500
private const val MAX_PAGE_DEPTH = 32
private const val MAX_FORM_DEPTH = 12
private const val MAX_GRAPHICS_DEPTH = 128
private const val MAX_TOKENS = 250_000
private const val MAX_OPERANDS = 128
private const val MAX_CONTENT_BYTES = 2_000_000
private const val INVISIBLE = 3
private const val MAX_RENDERING_MODE = 7
private val textOperators = setOf("Tj", "TJ", "'", "\"")

private fun unknown(): Nothing = throw PreflightStop(PdfAGap.CONTENT)

internal class PageTextInspection(private val result: Preflight) {
    private val visited = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    private val fonts = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    private var pages = 0
    private var tokens = MAX_TOKENS

    fun checkPages(catalog: COSDictionary) {
        val root = catalog.dict("Pages") ?: unknown()
        val promised = root.getInt("Count")
        checkBudget(promised <= MAX_PAGES)
        walk(root, null, 0)
        if (pages == 0 || pages != promised) unknown()
    }

    private fun walk(node: COSDictionary, inherited: COSDictionary?, depth: Int) {
        checkBudget(depth <= MAX_PAGE_DEPTH)
        if (!visited.add(node)) unknown()
        val resources = node.dict("Resources") ?: inherited
        when (node.getNameAsString("Type")) {
            "Pages" -> {
                val kids = node.getDictionaryObject("Kids") as? COSArray ?: unknown()
                kids.entries().forEach { walk(it as? COSDictionary ?: unknown(), resources, depth + 1) }
            }
            "Page" -> page(node, resources)
            else -> unknown()
        }
    }

    private fun page(node: COSDictionary, resources: COSDictionary?) {
        checkBudget(++pages <= MAX_PAGES)
        val reader = Content(resources, 0, TextState())
        node.getDictionaryObject("Contents").entries().forEach { reader.parse(it as? COSStream ?: unknown()) }
        reader.finish()
        node.getDictionaryObject("Annots").entries().forEach { annotation ->
            val dictionary = annotation as? COSDictionary ?: unknown()
            dictionary.dict("AP")?.let { checkAppearance(it, resources) }
        }
        val needsBlendingSpace = result.transparency && result.outputColorSpace == null
        val hasSpace = node.dict("Group")?.getDictionaryObject("CS") != null
        if (result.profile == PdfAProfile.A2B && needsBlendingSpace && !hasSpace) {
            // Without per-page compositing analysis we cannot say this page actually uses the resource.
            result.gaps += PdfAGap.BLENDING_SPACE
        }
    }

    private fun checkAppearance(appearance: COSDictionary, resources: COSDictionary?) {
        for (name in listOf("N", "R", "D")) {
            val entry = appearance.dict(name) ?: continue
            val streams = if (entry is COSStream) listOf(entry) else entry.keySet().map {
                entry.getDictionaryObject(it) as? COSStream ?: unknown()
            }
            for (stream in streams) {
                val reader = Content(stream.dict("Resources") ?: resources, 0, TextState())
                reader.parse(stream)
                reader.finish()
            }
        }
    }

    private data class TextState(val font: COSDictionary? = null, val mode: Int = 0)

    /** A page's stream array is a single content sequence; a form saves and restores its caller's state. */
    private inner class Content(
        private val resources: COSDictionary?,
        private val depth: Int,
        private var state: TextState,
    ) {
        private val operands = ArrayList<Any>()
        private val saved = ArrayDeque<TextState>()

        fun parse(stream: COSStream) {
            val parser = PDFStreamParser(result.streams.bytes(stream, MAX_CONTENT_BYTES))
            while (true) {
                val token = parser.parseNextToken() ?: break
                checkBudget(--tokens >= 0)
                if (token is Operator) {
                    execute(token.name)
                    operands.clear()
                } else {
                    checkBudget(operands.size < MAX_OPERANDS)
                    operands += token
                }
            }
        }

        fun finish() {
            if (operands.isNotEmpty() || saved.isNotEmpty()) unknown()
        }

        private fun execute(name: String) {
            when (name) {
                "q" -> {
                    checkBudget(saved.size < MAX_GRAPHICS_DEPTH)
                    saved.addLast(state)
                }
                "Q" -> state = saved.removeLastOrNull() ?: unknown()
                "Tf" -> state = state.copy(font = resource("Font"))
                "Tr" -> state = state.copy(mode = renderingMode())
                "gs" -> graphics()
                "Do" -> invokeObject()
                in textOperators -> showText()
                "rg", "RG" -> result.deviceColor("DeviceRGB")
                "k", "K" -> result.deviceColor("DeviceCMYK")
                "g", "G" -> result.deviceColor("DeviceGray")
                "BI", "sh", "scn", "SCN" -> result.gaps += PdfAGap.CONTENT
                "CS", "cs" -> result.deviceColor((operands.singleOrNull() as? COSName)?.name)
            }
        }

        private fun renderingMode(): Int {
            val mode = operands.singleOrNull() as? COSNumber ?: unknown()
            val number = mode.intValue()
            if (number !in 0..MAX_RENDERING_MODE || number.toFloat() != mode.floatValue()) unknown()
            return number
        }

        private fun graphics() {
            val setting = resource("ExtGState").getDictionaryObject("Font") ?: return
            if (setting !is COSArray || setting.size() != 2) unknown()
            state = state.copy(font = setting.getObject(0) as? COSDictionary ?: unknown())
        }

        private fun showText() {
            val text = operands.lastOrNull() as? COSBase ?: unknown()
            val nonempty = text.entries().any { it is COSString && it.bytes.isNotEmpty() }
            if (nonempty && state.mode != INVISIBLE) {
                val font = state.font ?: unknown()
                if (fonts.add(font)) result.checkFont(font)
            }
        }

        private fun resource(section: String): COSDictionary {
            val name = operands.firstOrNull() as? COSName ?: unknown()
            return resources?.dict(section)?.dict(name.name) ?: unknown()
        }

        private fun invokeObject() {
            val stream = resource("XObject") as? COSStream ?: unknown()
            when (stream.getNameAsString("Subtype")) {
                "Image" -> result.deviceColor(stream.getNameAsString("ColorSpace"))
                "Form" -> {
                    checkBudget(depth < MAX_FORM_DEPTH)
                    val form = Content(stream.dict("Resources") ?: resources, depth + 1, state)
                    form.parse(stream)
                    form.finish()
                }
                else -> unknown()
            }
        }
    }
}

// Color defaults and paint operators require deeper rendering analysis. Flag a gap rather than a violation.
private fun Preflight.deviceColor(space: String?) {
    when (space) {
        "DeviceRGB" -> if (outputColorSpace != "RGB ") gaps += PdfAGap.DEVICE_COLOR
        "DeviceCMYK" -> if (outputColorSpace != "CMYK") gaps += PdfAGap.DEVICE_COLOR
        "DeviceGray" -> if (outputColorSpace == null) gaps += PdfAGap.DEVICE_COLOR
    }
}

private const val MAX_FONT_BYTES = 4_000_000

/** Presence of the embedded program, not validation of glyph coverage or internal font tables. */
private fun Preflight.checkFont(font: COSDictionary) {
    val actual = when (font.getNameAsString("Subtype")) {
        "Type0" -> {
            val descendants = font.getDictionaryObject("DescendantFonts") as? COSArray ?: unknown()
            descendants.entries().singleOrNull() as? COSDictionary ?: unknown()
        }
        "Type3" -> {
            // Glyph procedures are content streams; there is no external font-program requirement.
            gaps += PdfAGap.CONTENT
            return
        }
        "Type1", "TrueType", "MMType1" -> font
        else -> unknown()
    }
    val descriptor = actual.dict("FontDescriptor")
    val programs = listOf("FontFile", "FontFile2", "FontFile3").mapNotNull { descriptor?.dict(it) as? COSStream }
    if (programs.isEmpty() || streams.bytes(programs.first(), MAX_FONT_BYTES).isEmpty()) {
        issues += PdfAIssue.UNEMBEDDED_FONT
    } else if (programs.size != 1) {
        gaps += PdfAGap.CONTENT
    }
}
