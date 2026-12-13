package dev.junta.firmamobile.acroform

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException

internal sealed interface FormInspection {
    data object NoForm : FormInspection
    data object UnsupportedXfa : FormInspection
    data object Encrypted : FormInspection
    data object Unreadable : FormInspection
    data object LimitExceeded : FormInspection
    data class Preview(val fields: List<FormField>) : FormInspection {
        override fun toString() = "Preview(fieldCount=${fields.size})"
    }
}

/** Names and labels are untrusted PDF metadata. They are for display, not logging or use as unique identifiers. */
internal data class FormField(
    val name: String,
    val label: String?,
    val required: Boolean,
    val readOnly: Boolean,
    val control: FieldControl,
) {
    override fun toString() = "FormField(required=$required, readOnly=$readOnly)"
}

internal sealed interface FieldControl {
    data class Text(val password: Boolean) : FieldControl

    /** null if absent, malformed or inconsistent across appearances. */
    data class CheckBox(val checked: Boolean?) : FieldControl

    /** One entry per option. An unnamed radio widget keeps its place as null. */
    data class Radio(val labels: List<String?>) : FieldControl
    data class Choice(val labels: List<String>, val combo: Boolean, val multiple: Boolean) : FieldControl
    data object PushButton : FieldControl
    data object Signature : FieldControl
    data object Unknown : FieldControl
}

/**
 * Blocking, offline inspection. Takes ownership of the stream and closes it, including on cancellation.
 * Reads the field tree, not page content, actions, JavaScript or XFA. Does not fill or save a PDF.
 * A signature field says nothing about the presence or validity of a digital signature.
 */
internal object AcroFormInspector {
    private const val SCRATCH_BYTES = 24L * 1024 * 1024

    fun inspect(source: InputStream): FormInspection = try {
        source.use {
            val memory = MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES)
            PDDocument.load(LimitedSource(it), "", null, null, memory).use(::inspectDocument)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: InvalidPasswordException) {
        FormInspection.Encrypted
    } catch (_: FormLimit) {
        FormInspection.LimitExceeded
    } catch (_: StackOverflowError) {
        FormInspection.LimitExceeded
    } catch (_: OutOfMemoryError) {
        FormInspection.LimitExceeded
    } catch (_: IOException) {
        FormInspection.Unreadable
    } catch (_: RuntimeException) {
        FormInspection.Unreadable
    }

    private fun inspectDocument(document: PDDocument): FormInspection {
        if (document.isEncrypted) return FormInspection.Encrypted
        // Do not use getAcroForm(): PDFBox may run form fixups or synthesize appearances.
        val raw = document.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM)
        val form = raw?.asDictionary()
        return when {
            form == null -> FormInspection.NoForm
            form.getDictionaryObject(COSName.XFA) != null -> FormInspection.UnsupportedXfa
            !form.containsKey(COSName.FIELDS) -> FormInspection.NoForm
            else -> {
                val roots = requireNotNull(form.getDictionaryObject(COSName.FIELDS) as? COSArray)
                if (roots.size() == 0) FormInspection.NoForm else AcroFieldTree().inspect(roots)
            }
        }
    }
}

internal class FormLimit : IOException()

/** PDFBox consumes this stream into its bounded, memory-only scratch storage. Probe at most one excess byte. */
private class LimitedSource(private val source: InputStream) : InputStream() {
    private var remaining = MAX_BYTES

    override fun read(): Int = source.read().also {
        if (it >= 0 && --remaining < 0) throw FormLimit()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val count = if (remaining == 0) 0 else source.read(buffer, offset, minOf(length, remaining))
        return when {
            count < 0 -> -1
            count > 0 -> {
                if (count > remaining) throw FormLimit()
                remaining -= count
                count
            }
            else -> readSingle(buffer, offset)
        }
    }

    private fun readSingle(buffer: ByteArray, offset: Int): Int {
        val byte = read()
        if (byte < 0) return -1
        buffer[offset] = byte.toByte()
        return 1
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
