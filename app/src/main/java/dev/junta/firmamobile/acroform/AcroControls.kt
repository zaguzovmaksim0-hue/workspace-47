package dev.junta.firmamobile.acroform

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString

private const val PASSWORD = 1 shl 13
private const val RADIO = 1 shl 15
private const val PUSH_BUTTON = 1 shl 16
private const val COMBO = 1 shl 17
private const val MULTI_SELECT = 1 shl 21
private const val OPTION_PAIR = 2
private const val MAX_OPTIONS = 2048

/** ISO 32000-1 §12.7.4. Never expose /DV, a text field's /V, a signature dictionary, or submission actions. */
internal class AcroControls {
    private var remainingOptions = MAX_OPTIONS

    fun describe(path: FieldPath, flags: Int, widgets: List<COSDictionary>): FieldControl {
        val type = path.inherited(COSName.FT)
        require(type is COSName)
        return when (type) {
            COSName.TX -> FieldControl.Text(flags and PASSWORD != 0)
            COSName.BTN -> button(path, flags, widgets)
            COSName.CH -> choice(path.field, flags)
            COSName.SIG -> FieldControl.Signature
            else -> FieldControl.Unknown
        }
    }

    private fun button(path: FieldPath, flags: Int, widgets: List<COSDictionary>): FieldControl = when {
        flags and PUSH_BUTTON != 0 -> FieldControl.PushButton
        flags and RADIO != 0 -> radio(path, widgets)
        else -> FieldControl.CheckBox(checked(path, widgets))
    }

    private fun checked(path: FieldPath, widgets: List<COSDictionary>): Boolean? {
        val group = widgets.ifEmpty { listOf(path.field) }
        val states = listOfNotNull(path.inherited(COSName.V)) + group.mapNotNull { it.getDictionaryObject(COSName.AS) }
        val state = states.firstOrNull() as? COSName ?: return null
        return when {
            state.name.isEmpty() || states.any { it != state } -> null
            // A checkbox may omit the off appearance from /AP /N.
            state.name == "Off" -> false
            group.any { it.normalStates()?.containsKey(state) == false } -> null
            else -> true
        }
    }

    private fun radio(path: FieldPath, widgets: List<COSDictionary>): FieldControl.Radio {
        val options = path.inherited(COSName.OPT)
        val labels = if (options != null) {
            require(options is COSArray && (widgets.isEmpty() || widgets.size == options.size()))
            reserve(options.size())
            List(options.size()) { requireNotNull(options.getObject(it)).displayText() }
        } else {
            val group = widgets.ifEmpty { listOf(path.field) }
            reserve(group.size)
            group.map { it.onLabel() }
        }
        return FieldControl.Radio(labels)
    }

    private fun COSDictionary.normalStates(): COSDictionary? {
        val appearance = getDictionaryObject(COSName.AP) as? COSDictionary
        val states = appearance?.getDictionaryObject(COSName.N) as? COSDictionary
        // A normal appearance stream is not a set of possible states.
        return states?.takeUnless { it is COSStream }
    }

    private fun COSDictionary.onLabel(): String? =
        normalStates()?.takeIf { it.size() <= OPTION_PAIR }
            ?.keySet()?.singleOrNull { it.name != "Off" }?.name?.boundedLabel()

    private fun choice(field: COSDictionary, flags: Int): FieldControl.Choice {
        val options = field.getDictionaryObject(COSName.OPT)
        val labels = if (options != null) {
            require(options is COSArray)
            reserve(options.size())
            List(options.size()) { optionLabel(requireNotNull(options.getObject(it))) }
        } else {
            emptyList()
        }
        return FieldControl.Choice(labels, flags and COMBO != 0, flags and MULTI_SELECT != 0)
    }

    private fun optionLabel(option: COSBase): String {
        if (option !is COSArray) return option.displayText()
        require(option.size() == OPTION_PAIR && option.getObject(0) is COSString)
        return requireNotNull(option.getObject(1)).displayText()
    }

    private fun reserve(count: Int) {
        if (count > remainingOptions) throw FormLimit()
        remainingOptions -= count
    }
}
