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
        val width = upperRightX - lowerLeftX
        val height = upperRightY - lowerLeftY
        require(width in MIN_WIDTH..MAX_WIDTH && height in MIN_HEIGHT..MAX_HEIGHT)
        require(width >= height * MIN_ASPECT && width <= height * MAX_ASPECT)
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
        private const val MIN_WIDTH = 100
        private const val MIN_HEIGHT = 24
        private const val MAX_WIDTH = 480
        private const val MAX_HEIGHT = 160
        private const val MIN_ASPECT = 2
        private const val MAX_ASPECT = 8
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
