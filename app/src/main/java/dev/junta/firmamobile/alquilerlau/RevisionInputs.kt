package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.time.LocalDate

internal enum class RentIndex { IPC, IGC, IRAV }

internal sealed interface RentPact {
    data object None : RentPact
    data object Unspecified : RentPact
    data object Ipc : RentPact
    data object Irav : RentPact
    data object Igc : RentPact

    data class Fixed(val percent: BigDecimal) : RentPact {
        init {
            percent.checkPercent()
        }
    }
}

/**
 * Caller-verified latest available annual percentage variations as of a specific anniversary.
 * These are percentage points, e.g. 2.1 means 2.1%, never guessed or fetched. IGC is effective,
 * after any legally applicable floor or ceiling. Null is unknown and is never treated as zero.
 */
internal data class PublishedRates(
    val asOf: LocalDate,
    val ipc: BigDecimal? = null,
    val irav: BigDecimal? = null,
    val igc: BigDecimal? = null,
) {
    init {
        asOf.checkBounds()
        ipc?.checkPercent()
        irav?.checkPercent()
        igc?.checkPercent()
    }

    operator fun get(index: RentIndex) = when (index) {
        RentIndex.IPC -> ipc
        RentIndex.IRAV -> irav
        RentIndex.IGC -> igc
    }
}

/** Verified local maximum price comparison, distinct from the national annual change index. */
internal data class PriceContext(val aboveApplicableLimit: Boolean, val newlyAgreedPercent: BigDecimal? = null) {
    init {
        newlyAgreedPercent?.checkPercent()
    }
}

internal data class Revision(
    val anniversary: LocalDate,
    val currentRent: BigDecimal,
    val pact: RentPact,
    val rates: PublishedRates?,
    val writtenNotice: LocalDate? = null,
    val extraordinary: PriceContext? = null,
) {
    init {
        anniversary.checkBounds()
        currentRent.requireAmount(positive = true)
        writtenNotice?.checkBounds()
        require(writtenNotice == null || writtenNotice >= anniversary)
    }
}

private val percentLimit = BigDecimal("100")
private const val MAX_RATE_SCALE = 8
private const val MAX_RATE_DIGITS = 11

private fun BigDecimal.checkPercent() {
    require(scale() in 0..MAX_RATE_SCALE && precision() <= MAX_RATE_DIGITS)
    require(this > -percentLimit && this <= percentLimit)
}
