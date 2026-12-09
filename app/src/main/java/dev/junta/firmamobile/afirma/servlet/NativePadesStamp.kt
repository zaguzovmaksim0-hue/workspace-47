package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import java.nio.charset.Charset
import java.security.cert.X509Certificate
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle

/** Only the selected signing certificate can supply a name. Never use portal metadata or PDF /Name. */
internal data class NativePadesCaption(val owner: String? = null, val signedAt: Instant? = null) {
    companion object {
        fun forSigner(certificate: X509Certificate?, at: Instant?): NativePadesCaption {
            val subject = certificate?.subjectX500Principal?.let { X500Name.getInstance(it.encoded) }
            val cn = subject?.getRDNs(BCStyle.CN)?.singleOrNull()?.typesAndValues
                ?.singleOrNull { it.type == BCStyle.CN }?.value as? ASN1String
            return NativePadesCaption(cn?.string, at)
        }
    }
}

/** Courier's base-14 advance is exactly 600/1000 em for WinAnsi glyphs. Lay out in actual
 * printed points; never stretch a fixed-size text block or print a partially fitting name. */
private object StampTypography {
    private const val PADDING = 2.5f
    private const val ADVANCE = 0.6f
    private const val LEADING = 1.2f
    private const val DESCENT = 0.25f
    private const val MAX_NAME = 256
    private const val GENERIC = "Firma digital"
    private const val HEX = "0123456789ABCDEF"
    private const val MAX_WHOLE_POINT = 12
    private const val MIN_WHOLE_POINT = 8
    private const val MIN_POINT = 7.5f
    private const val NIBBLE_BITS = 4
    private const val NIBBLE_MASK = 0xf
    private const val BYTE_MASK = 0xff
    private val fontSizes = (MAX_WHOLE_POINT downTo MIN_WHOLE_POINT).map(Int::toFloat) + MIN_POINT
    private val encoding = Charset.forName("windows-1252")
    private val spaces = Regex("""[\p{Z}\s]+""")
    private val invisible = Regex("""[\p{Cc}\p{Cf}]""")
    private val identitySuffix = Regex("""(?i)\s+(?:-\s*(?:NIF|NIE|DNI)\b.*|\(R:\s*[^)]*\))$""")
    private val utc = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC)

    private data class Layout(val font: Float, val lines: List<String>)

    fun content(width: Float, height: Float, caption: NativePadesCaption): String {
        val date = caption.signedAt?.let(utc::format)
        val owner = caption.owner?.let(::cleanOwner)
        val layout = owner?.let { fit(it, date, width, height) } ?: checkNotNull(fit(GENERIC, date, width, height))
        val pitch = layout.font * LEADING
        val bottom = (height - pitch * layout.lines.size) / 2 + layout.font * DESCENT
        return buildString {
            append("q 1 1 1 rg 0 0 $width $height re f 0 0 0 RG 1 w 1 1 ${width - 2f} ${height - 2f} re S ")
            append("0 0 0 rg\n")
            layout.lines.forEachIndexed { i, line ->
                val baseline = bottom + (layout.lines.lastIndex - i) * pitch
                append("BT /F1 ${layout.font} Tf 1 0 0 1 $PADDING $baseline Tm <${hex(line)}> Tj ET\n")
            }
            append("Q\n")
        }
    }

    private fun cleanOwner(input: String): String? {
        if (input.length > MAX_NAME) return null
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFC)
        val visible = normalized.replace(spaces, " ").replace(invisible, "").trim().replace(identitySuffix, "")
        return visible.takeIf { it.isNotBlank() && encoding.newEncoder().canEncode(it) }
    }

    private fun fit(title: String, date: String?, width: Float, height: Float): Layout? =
        fontSizes.firstNotNullOfOrNull { size ->
            val columns = ((width - 2 * PADDING) / (size * ADVANCE)).toInt()
            val lines = wrap(title, columns) + listOfNotNull(date)
            if (lines.all { it.length <= columns } && lines.size * size * LEADING <= height - 2 * PADDING) {
                Layout(size, lines)
            } else null
        }

    private fun wrap(text: String, columns: Int): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        for (word in text.split(' ')) {
            if (current.isNotEmpty() && current.length + 1 + word.length > columns) {
                lines.add(current)
                current = ""
            }
            current = if (current.isEmpty()) word else "$current $word"
        }
        return lines + current
    }

    private fun hex(line: String) = buildString {
        for (byte in line.toByteArray(encoding)) {
            val n = byte.toInt() and BYTE_MASK
            append(HEX[n ushr NIBBLE_BITS])
            append(HEX[n and NIBBLE_MASK])
        }
    }
}

/** The same deterministic appearance is reconstructed when checking the signed output. */
internal object NativePadesStamp {
    private const val LEGACY_WIDTH = 160f
    private const val LEGACY_HEIGHT = 32f
    private const val LEGACY = "q 1 1 1 rg 0 0 160 32 re f 0 0 0 RG 1 w 1 1 158 30 re S " +
        "0 0 0 rg BT /F1 14 Tf 12 11 Td (Digitally signed) Tj ET Q\n"

    private data class Specification(
        val width: Float, val height: Float, val text: String, val legacy: Boolean = false,
    ) {
        fun resources(): COSDictionary {
            val font = COSDictionary().apply {
                setName(COSName.TYPE, "Font")
                setName(COSName.SUBTYPE, "Type1")
                setName(COSName.BASE_FONT, if (legacy) "Helvetica" else "Courier")
                if (!legacy) setName(COSName.ENCODING, "WinAnsiEncoding")
            }
            val fonts = COSDictionary().apply { setItem(COSName.getPDFName("F1"), font) }
            return COSDictionary().apply { setItem(COSName.FONT, fonts) }
        }
    }

    private fun specification(resolved: NativePadesGeometry, caption: NativePadesCaption): Specification {
        val width = resolved.displayWidth
        val height = resolved.displayHeight
        return Specification(width, height, StampTypography.content(width, height, caption))
    }

    @JvmOverloads
    fun appearance(document: PDDocument, resolved: NativePadesGeometry,
        caption: NativePadesCaption = NativePadesCaption()): PDAppearanceStream {
        val spec = specification(resolved, caption)
        return PDAppearanceStream(document).apply {
            bBox = PDRectangle(spec.width, spec.height)
            cosObject.setItem(COSName.MATRIX, COSArray().apply {
                resolved.matrix(spec.width, spec.height).forEach { add(COSFloat(it)) }
            })
            cosObject.setItem(COSName.RESOURCES, spec.resources())
            cosObject.createOutputStream().use { it.write(spec.text.toByteArray(Charsets.US_ASCII)) }
        }
    }

    @JvmOverloads
    fun matches(widget: PDAnnotationWidget, resolved: NativePadesGeometry,
        caption: NativePadesCaption = NativePadesCaption()): Boolean = runCatching {
        val stream = checkNotNull(widget.appearance?.normalAppearance?.appearanceStream)
        matches(stream, resolved, specification(resolved, caption)) ||
            (caption.owner == null && matches(stream, resolved,
                Specification(LEGACY_WIDTH, LEGACY_HEIGHT, LEGACY, true)))
    }.getOrDefault(false)

    private fun matches(stream: PDAppearanceStream, resolved: NativePadesGeometry, spec: Specification): Boolean {
        val bbox = checkNotNull(stream.bBox)
        val actual = stream.cosObject.getDictionaryObject(COSName.MATRIX) as COSArray
        return NativePadesRect.from(bbox) == NativePadesRect(0f, 0f, spec.width, spec.height) &&
            actual.toFloatArray().toList() == resolved.matrix(spec.width, spec.height) &&
            NativePadesWidgetHistory.fingerprint(stream.cosObject.getDictionaryObject(COSName.RESOURCES)) ==
            NativePadesWidgetHistory.fingerprint(spec.resources()) &&
            stream.cosObject.createInputStream().use { input ->
                spec.text.all { input.read() == it.code } && input.read() == -1
            }
    }
}
