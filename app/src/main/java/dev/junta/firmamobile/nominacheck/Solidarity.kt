package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal

internal data class Band(val base: BigDecimal, val rate: Rate) {
    val employee = base.atPercent(rate.employee)
    val employer = base.atPercent(rate.employer)
}

/**
 * RDL 3/2026 art. 3: https://www.boe.es/buscar/act.php?id=BOE-A-2026-2548#a3
 * RD 2064/1995 art. 72 bis and Orden PJC/297/2026 art. 17: use uncapped CC remuneration, not
 * the capped base, the gross cash payment, or AT/EP. Round each band's shares independently.
 */
internal data class Solidarity(val first: Band, val second: Band, val third: Band) {
    val employee = first.employee + second.employee + third.employee
    val employer = first.employer + second.employer + third.employer

    companion object {
        fun assess(bases: ContributionBases): Solidarity {
            val cap = bases.commonCeiling
            val firstLimit = (cap * BigDecimal("1.10")).euros()
            val secondLimit = (cap * BigDecimal("1.50")).euros()
            val raw = bases.uncappedCommon
            return Solidarity(
                Band((raw.min(firstLimit) - cap).max(ZERO_EUR), Rate(BigDecimal("0.19"), BigDecimal("0.96"))),
                Band((raw.min(secondLimit) - firstLimit).max(ZERO_EUR), Rate(BigDecimal("0.21"), BigDecimal("1.04"))),
                Band((raw - secondLimit).max(ZERO_EUR), Rate(BigDecimal("0.24"), BigDecimal("1.22"))),
            )
        }
    }
}
