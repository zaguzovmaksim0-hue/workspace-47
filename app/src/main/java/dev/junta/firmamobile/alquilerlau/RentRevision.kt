package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

internal enum class ReviewReason {
    NOT_COVERED,
    NOT_AN_ACTIVE_ANNIVERSARY,
    HISTORICAL_MEASURE,
    SIGNING_CUTOVER,
    WRONG_PUBLICATION_DATE,
    NOTICE_OUTSIDE_PERIOD,
    CHECK_REFERENCE_PRICE,
}

internal sealed interface RentResult {
    data object NoPact : RentResult
    data class Review(val reason: ReviewReason) : RentResult
    data class NeedIndex(val index: RentIndex) : RentResult

    /** Quoted annual change, not arrears. A missing written notice means no date of enforceability. */
    data class Estimate(
        val limitIndex: RentIndex,
        val appliedPercent: BigDecimal,
        val nextRent: BigDecimal,
        val payableFrom: YearMonth?,
        val projection: Boolean,
    ) : RentResult
}

/**
 * LAU art. 18 and DA 11; INE BOE-A-2024-26685 effective 01/01/2025. INE describes contracts
 * signed AFTER 26/05/2023; refer the exact boundary for review rather than silently choosing IPC.
 * BOE-A-2026-20823 arts. 3–4 and DF 6 also affect earlier contracts from 08/10/2026.
 * This is a single ordinary annual update on a confirmed active lease, not a new-rent price check.
 */
internal fun Lease.reviewRent(input: Revision): RentResult {
    val issue = screening(input)
    return when {
        issue != null -> RentResult.Review(issue)
        input.pact == RentPact.None -> RentResult.NoPact
        input.rates != null && input.rates.asOf != input.anniversary ->
            RentResult.Review(ReviewReason.WRONG_PUBLICATION_DATE)
        input.anniversary in emergencyPeriod && input.extraordinary == null ->
            RentResult.Review(ReviewReason.CHECK_REFERENCE_PRICE)
        else -> annualEstimate(input)
    }
}

private fun Lease.screening(input: Revision): ReviewReason? {
    val on = input.anniversary
    val end = renewals()?.latestTacitExpiry
    return when {
        end == null -> ReviewReason.NOT_COVERED
        on <= startsOn || on >= end || startsOn.withYear(on.year) != on ->
            ReviewReason.NOT_AN_ACTIVE_ANNIVERSARY
        input.pact == RentPact.None -> null
        input.writtenNotice != null && noticeOutsidePeriod(input.writtenNotice, on, end) ->
            ReviewReason.NOTICE_OUTSIDE_PERIOD
        on < firstIndexYear || on in springMeasure || on == Lau.repealedTransition ->
            ReviewReason.HISTORICAL_MEASURE
        signedOn == Lau.housingLaw && on < Lau.reform -> ReviewReason.SIGNING_CUTOVER
        else -> null
    }
}

// An older, unnotified review may require several indices and the actual renewal history.
// Do not invent a collectible month from one year's data in that case.
private fun Lease.noticeOutsidePeriod(notice: LocalDate, on: LocalDate, end: LocalDate): Boolean {
    val nextAnniversary = startsOn.withYear(on.year + 1)
    return notice >= nextAnniversary || YearMonth.from(notice).plusMonths(1).atDay(1) >= end
}

private fun Lease.annualEstimate(input: Revision): RentResult {
    val on = input.anniversary
    val index = if (on >= Lau.reform || signedOn > Lau.housingLaw) RentIndex.IRAV else RentIndex.IPC
    val ceiling = input.rates?.get(index)
    val emergency = input.extraordinary?.takeIf { on in emergencyPeriod }
    val negotiated = emergency?.newlyAgreedPercent ?: (input.pact as? RentPact.Fixed)?.percent
    return when {
        ceiling == null -> RentResult.NeedIndex(index)
        negotiated != null -> input.applyRate(negotiated, index, ceiling, emergency)
        else -> {
            val method = input.pact.index(signedOn)
            val agreed = input.rates[method]
            if (agreed == null) RentResult.NeedIndex(method) else input.applyRate(agreed, index, ceiling, emergency)
        }
    }
}

private fun RentPact.index(signedOn: LocalDate): RentIndex = when (this) {
    RentPact.Ipc -> RentIndex.IPC
    RentPact.Irav -> RentIndex.IRAV
    RentPact.Igc -> RentIndex.IGC
    RentPact.Unspecified -> if (signedOn >= Lau.reform) RentIndex.IRAV else RentIndex.IGC
    is RentPact.Fixed, RentPact.None -> error("Non-indexed clause")
}

private fun Revision.applyRate(
    agreed: BigDecimal,
    index: RentIndex,
    ceiling: BigDecimal,
    emergency: PriceContext?,
): RentResult.Estimate {
    val cap = when {
        emergency == null -> ceiling
        emergency.aboveApplicableLimit -> BigDecimal.ZERO
        emergency.newlyAgreedPercent == null -> minOf(ceiling, temporaryLimit)
        else -> ceiling
    }
    val percent = minOf(agreed, maxOf(BigDecimal.ZERO, cap))
    val next = (currentRent + currentRent.multiply(percent).movePointLeft(2)).euros()
    return RentResult.Estimate(
        index, percent, next, writtenNotice?.let { YearMonth.from(it).plusMonths(1) },
        projection = anniversary > Lau.checkedThrough,
    )
}

private val firstIndexYear = LocalDate.parse("2025-01-01")
private val springMeasure = LocalDate.parse("2026-03-22")..LocalDate.parse("2026-04-29")
private val emergencyPeriod = Lau.reform..LocalDate.parse("2027-12-31")
private val temporaryLimit = BigDecimal("2")
