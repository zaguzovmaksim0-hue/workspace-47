package dev.junta.firmamobile.catastroref

import java.util.Locale

/** A supported, checked reference or an explicit issue. No network or registry lookup. */
sealed interface CadastralCheck

enum class ReferenceIssue : CadastralCheck {
    WRONG_LENGTH,
    UNSUPPORTED_CHARACTER,
    CHECKSUM_MISMATCH,

    /** Both controls agree, but the shape is outside the supported DGC layouts. */
    UNSUPPORTED_LAYOUT,
}

/**
 * Syntax, not a legal classification: a change of property class need not change the identifier
 * (RD 417/2006, art. 18.2). Keep the codes as printed, including leading zeros.
 */
sealed class ParcelLayout {
    class Urban internal constructor(
        val block: String,
        val plot: String,
        val mapSheet: String,
    ) : ParcelLayout() {
        val isDiseminado: Boolean get() = mapSheet.startsWith("00")
    }

    class Rural internal constructor(
        val delegation: String,
        val municipality: String,
        val sector: Char,
        val polygon: String,
        val plot: String,
    ) : ParcelLayout()

    final override fun toString(): String = "ParcelLayout(<redacted>)"
}

/**
 * Offline typo check of the identifier in RDL 1/2004, art. 6.3, not proof of registration or ownership.
 * Layouts: Dirección General del Catastro, Circular 07.04/06, instructions 1–2, and CSGC Bloque VI,
 * tema 25 (including the legacy urbano en diseminado). https://www.catastro.hacienda.gob.es/documentos/07042006.pdf
 */
class CadastralReference private constructor(
    val canonical: String,
    val layout: ParcelLayout,
) : CadastralCheck {
    val parcelKey: String = canonical.take(PARCEL_LENGTH)
    val unit: String = canonical.substring(PARCEL_LENGTH, BODY_LENGTH)
    val controlLetters: String = canonical.substring(BODY_LENGTH)

    /** The 14-character building/parcel prefix coincides. This alone cannot identify a building or unit. */
    fun sameParcelAs(other: CadastralReference): Boolean = parcelKey == other.parcelKey

    override fun toString(): String = "CadastralReference(<redacted>)"

    companion object {
        private const val FULL_LENGTH = 20
        private const val BODY_LENGTH = 18
        private const val PARCEL_LENGTH = 14
        private const val HALF_LENGTH = PARCEL_LENGTH / 2
        private const val DELEGATION_LENGTH = 2
        private const val POLYGON_LENGTH = 3
        private const val ALPHABET = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ"
        private const val CONTROLS = "MQWERTYUIOPASDFGHJKLBZX"
        private val weights = intArrayOf(13, 15, 12, 5, 4, 17, 9, 21, 3, 7, 1)
        private val allowed = Regex("[0-9a-zA-ZñÑ]+")
        private val urban = Regex("([0-9]{5})([0-9]{2})([A-ZÑ]{2}[0-9]{4}[A-ZÑ])[0-9]{4}")
        private val scattered = Regex("(00[0-9]{3})([0-9]{2})(00[A-ZÑ]{2}[0-9]{2}[A-ZÑ])[0-9]{4}")
        private val rural = Regex("([0-9]{5})([A-ZÑ])([0-9]{8})[0-9]{4}")

        /** Accept only the complete, ungrouped reference. Validate before folding to reject lookalikes. */
        fun parse(input: String): CadastralCheck = when {
            input.length != FULL_LENGTH -> ReferenceIssue.WRONG_LENGTH
            !allowed.matches(input) -> ReferenceIssue.UNSUPPORTED_CHARACTER
            else -> verify(input.uppercase(Locale.ROOT))
        }

        private fun verify(code: String): CadastralCheck {
            // DC1 and DC2 each weight one seven-character half plus the same four-character unit.
            val unit = code.substring(PARCEL_LENGTH, BODY_LENGTH)
            val first = control(code.take(HALF_LENGTH) + unit)
            val second = control(code.substring(HALF_LENGTH, PARCEL_LENGTH) + unit)
            if (code[BODY_LENGTH] != first || code.last() != second) return ReferenceIssue.CHECKSUM_MISMATCH
            return layoutOf(code.take(BODY_LENGTH))?.let { CadastralReference(code, it) }
                ?: ReferenceIssue.UNSUPPORTED_LAYOUT
        }

        private fun control(part: String): Char {
            val sum = part.indices.sumOf { index ->
                val ch = part[index]
                // A = 1, N = 14, Ñ = 15, O = 16, ..., Z = 27. Digits retain their numeric values.
                val value = if (ch in '0'..'9') ch - '0' else ALPHABET.indexOf(ch) + 1
                weights[index] * value
            }
            return CONTROLS[sum % CONTROLS.length]
        }

        private fun layoutOf(body: String): ParcelLayout? {
            val sheet = urban.matchEntire(body) ?: scattered.matchEntire(body)
            if (sheet != null) {
                val (block, plot, mapSheet) = sheet.destructured
                return ParcelLayout.Urban(block, plot, mapSheet)
            }
            return rural.matchEntire(body)?.let { match ->
                val (district, sector, land) = match.destructured
                ParcelLayout.Rural(
                    delegation = district.take(DELEGATION_LENGTH),
                    municipality = district.drop(DELEGATION_LENGTH),
                    sector = sector.single(),
                    polygon = land.take(POLYGON_LENGTH),
                    plot = land.drop(POLYGON_LENGTH),
                )
            }
        }
    }
}
