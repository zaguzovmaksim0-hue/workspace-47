package dev.junta.firmamobile.safeshare

import java.text.Normalizer
import java.time.LocalDate
import java.util.Collections
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Explicit, single-use instructions. A mask is a user decision, never an inferred field.
 * The person must check the recipient's requirements and inspect the actual copy before use.
 * A watermark does not prevent reuse and this derivative is not a signed original.
 */
internal class SafeShareRequest(
    recipient: String,
    val date: LocalDate,
    pages: List<SafeSharePage>,
    val grayscale: Boolean = false,
) {
    val recipient: String
    val pages: List<SafeSharePage>

    init {
        require(date.year in 1..MAX_YEAR)
        require(recipient.length in 1..MAX_RECIPIENT_INPUT)
        this.recipient = Normalizer.normalize(recipient, Normalizer.Form.NFC).trim(' ')
        require(this.recipient.length in 1..MAX_RECIPIENT)
        require(this.recipient.all(::printable) && this.recipient.any(Char::isLetterOrDigit))
        require(pages.size in 1..MAX_SELECTED)
        this.pages = Collections.unmodifiableList(ArrayList(pages))
        require(this.pages.map { it.index }.distinct().size == this.pages.size)
    }

    override fun toString() = "SafeShareRequest(redacted)"

    private companion object {
        const val MAX_SELECTED = 6
        const val MAX_YEAR = 9999
        const val MAX_RECIPIENT_INPUT = 96
        const val MAX_RECIPIENT = 48

        // Restrict to predictable, visible left-to-right glyphs. No format controls or line separators.
        fun printable(c: Char): Boolean = c in '0'..'9' || c in " .,'’&+-()/@ºª·" ||
            c.isLetter() && (c in 'A'..'z' || c in 'À'..'ɏ' || c in 'Α'..'ӿ')
    }
}

/** Zero-based source index. An explicit empty list means the user chose not to mask this page. */
internal class SafeSharePage(val index: Int, masks: List<SafeShareRegion>) {
    val masks: List<SafeShareRegion>

    init {
        require(index in 0 until MAX_SOURCE_PAGES)
        require(masks.size <= MAX_MASKS)
        this.masks = Collections.unmodifiableList(ArrayList(masks))
    }

    companion object {
        const val MAX_SOURCE_PAGES = 48
        private const val MAX_MASKS = 32
    }
}

/**
 * Normalized edges of a signature, document number, IBAN or other area chosen by the user.
 * Coordinates start at the top left of the visible, cropped and oriented page, without letterboxing.
 */
internal class SafeShareRegion(
    private val left: Double,
    private val top: Double,
    private val right: Double,
    private val bottom: Double,
) {
    init {
        require(left >= 0.0 && left < right && right <= 1.0)
        require(top >= 0.0 && top < bottom && bottom <= 1.0)
    }

    /** Round out, with a small bleed for antialiasing at the edges. Right and bottom are exclusive. */
    fun cover(width: Int, height: Int): PixelBounds = PixelBounds(
        (floor(left * width).toInt() - BLEED).coerceAtLeast(0),
        (floor(top * height).toInt() - BLEED).coerceAtLeast(0),
        (ceil(right * width).toInt() + BLEED).coerceAtMost(width),
        (ceil(bottom * height).toInt() + BLEED).coerceAtMost(height),
    )

    private companion object {
        const val BLEED = 2
    }
}

internal class PixelBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)
