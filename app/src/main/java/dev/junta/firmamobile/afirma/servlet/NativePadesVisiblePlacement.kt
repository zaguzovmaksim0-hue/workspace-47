package dev.junta.firmamobile.afirma.servlet

/** PDF user-space points, not screen pixels. Only a single page is supported. */
internal data class NativePadesVisiblePlacement(
    val page: Int,
    val lowerLeftX: Int,
    val lowerLeftY: Int,
    val upperRightX: Int,
    val upperRightY: Int,
) {
    init {
        require(page == LAST_PAGE || page in 1..MAX_PAGES)
        require(lowerLeftX in 0..MAX_POINT && lowerLeftY in 0..MAX_POINT)
        require(upperRightX in 0..MAX_POINT && upperRightY in 0..MAX_POINT)
        require(upperRightX - lowerLeftX >= MIN_EDGE && upperRightY - lowerLeftY >= MIN_EDGE)
    }

    fun resolve(pageCount: Int): Int {
        require(pageCount in 1..MAX_PAGES)
        require(page == LAST_PAGE || page <= pageCount)
        return if (page == LAST_PAGE) pageCount - 1 else page - 1
    }

    fun fits(left: Float, bottom: Float, right: Float, top: Float): Boolean =
        listOf(left, bottom, right, top).all { it.isFinite() } &&
            lowerLeftX >= left && lowerLeftY >= bottom && upperRightX <= right && upperRightY <= top

    companion object {
        const val LAST_PAGE = -1
        private const val MAX_PAGES = 2_000
        private const val MAX_POINT = 14_400
        private const val MIN_EDGE = 12
        private const val PAGE = "signaturePage"
        private val COORDINATES = listOf(
            "signaturePositionOnPageLowerLeftX", "signaturePositionOnPageLowerLeftY",
            "signaturePositionOnPageUpperRightX", "signaturePositionOnPageUpperRightY",
        )
        private const val LOWER_LEFT_X = 0
        private const val LOWER_LEFT_Y = 1
        private const val UPPER_RIGHT_X = 2
        private const val UPPER_RIGHT_Y = 3
        val properties: Set<String> = COORDINATES.toSet() + PAGE
        private val integer = Regex("0|[1-9][0-9]{0,4}")

        fun parse(values: Map<String, String>): NativePadesVisiblePlacement? {
            if (values.keys.none { it in properties }) return null
            val coordinates = COORDINATES.map { key -> strictInt(requireNotNull(values[key])) }
            val page = values[PAGE]?.let { if (it == "-1") LAST_PAGE else strictInt(it) } ?: LAST_PAGE
            return NativePadesVisiblePlacement(page, coordinates[LOWER_LEFT_X], coordinates[LOWER_LEFT_Y],
                coordinates[UPPER_RIGHT_X], coordinates[UPPER_RIGHT_Y])
        }

        private fun strictInt(value: String): Int {
            require(integer.matches(value))
            return value.toInt()
        }
    }
}
