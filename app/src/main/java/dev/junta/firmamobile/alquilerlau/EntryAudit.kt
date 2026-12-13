package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal

/**
 * Signing costs, excluding rent. Guarantee is the value of all additional security combined.
 * Agency includes management and formalisation, not separately requested optional services.
 */
internal data class EntryCharges(
    val deposit: BigDecimal,
    val guarantee: BigDecimal,
    val agency: BigDecimal,
) {
    init {
        deposit.requireAmount()
        guarantee.requireAmount()
        agency.requireAmount()
    }
}

internal enum class Flag {
    DEPOSIT_LOW, DEPOSIT_HIGH, GUARANTEE_HIGH, TOTAL_SECURITY_HIGH, AGENCY_FEE, MANUAL_REVIEW,
}

/** A null limit is not permission to charge: the ordinary national rule does not decide that fee. */
internal class EntryAudit(
    val regime: Regime,
    val requiredDeposit: BigDecimal?,
    val guaranteeLimit: BigDecimal?,
    val agencyLimit: BigDecimal?,
    charges: EntryCharges,
) {
    val securityLimit = guaranteeLimit?.let { it + requireNotNull(requiredDeposit) }
    val quotedTotal = (charges.deposit + charges.guarantee + charges.agency).euros()
    val flags = buildSet {
        when {
            requiredDeposit == null -> add(Flag.MANUAL_REVIEW)
            charges.deposit < requiredDeposit -> add(Flag.DEPOSIT_LOW)
            charges.deposit > requiredDeposit -> add(Flag.DEPOSIT_HIGH)
        }
        if (guaranteeLimit != null && charges.guarantee > guaranteeLimit) add(Flag.GUARANTEE_HIGH)
        if (securityLimit != null && charges.deposit + charges.guarantee > securityLimit) add(Flag.TOTAL_SECURITY_HIGH)
        if (agencyLimit != null && charges.agency > agencyLimit) add(Flag.AGENCY_FEE)
    }
}

/** LAU arts. 20 and 36. The 5/7-year test is on the agreed term, not projected extensions. */
internal fun Lease.audit(charges: EntryCharges): EntryAudit {
    val rent = monthlyRent.euros()
    val deposit = when (regime) {
        Regime.REVIEW -> null
        Regime.OTHER_USE -> rent + rent
        else -> rent
    }
    val guarantee = when {
        regime == Regime.TEMPORARY -> rent
        regime.primary && firstTermMonths <= landlord.minimumYears * MONTHS_PER_YEAR -> rent + rent
        else -> null
    }
    val protectedAgency = when (regime) {
        Regime.HOME_2019 -> landlord == Landlord.COMPANY
        Regime.HOME_2023, Regime.HOME_2026, Regime.TEMPORARY -> true
        else -> false
    }
    return EntryAudit(regime, deposit, guarantee, if (protectedAgency) BigDecimal.ZERO.euros() else null, charges)
}
