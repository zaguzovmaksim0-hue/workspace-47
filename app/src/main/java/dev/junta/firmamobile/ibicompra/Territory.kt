package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Ordinary, single, full-title dwelling; private individual outside large-holder/special regimes.
 * Ministerio de Hacienda, Tributación Autonómica 2026 (23 Sep), I annexes V/VI; IV pp. 341–461:
 * https://www.hacienda.gob.es/sgfal/financiacionterritorial/autonomica/capitulo-iv-tributacion-autonomica-2026.pdf
 *
 * Navarra DFL 129/1999 arts. 7–8, 20, 22; Basque housing rates, NOT the generic real estate rate:
 * Álava NF 11/2003, Bizkaia NF 1/2011 arts. 13 and 58.35, Gipuzkoa NF 18/1987 arts. 11 and 41.
 * First home delivery deeds are AJD-exempt in the three Basque provinces. Ceuta and Melilla:
 * RDL 1/1993 arts. 11, 31 and 57 bis (property and competent registry both local).
 */
internal enum class Territory(
    private val transfer: (BigDecimal, LocalDate) -> TaxLine,
    deedPercent: String,
) {
    ANDALUCIA(fixed("7"), "1.2"),
    ARAGON(
        marginal("0" to "8", "400000" to "8.5", "450000" to "9", "500000" to "9.5", "750000" to "10"),
        "1.5",
    ),
    ASTURIAS(
        { base, _ -> whole(Tax.ITP, base, "8", "300000" to "9", "500000" to "10") },
        "1.2",
    ),
    BALEARES(
        marginal(
            "0" to "8", "400000" to "9", "600000" to "10", "1000000" to "12", "2000000" to "13",
            mean = Mean.BALEARIC,
        ),
        "1.5",
    ),
    CANARIAS(fixed("6.5"), "1"),
    CANTABRIA(fixed("9"), "1.5"),
    CASTILLA_LA_MANCHA(fixed("9"), "1.5"),
    CASTILLA_Y_LEON(marginal("0" to "8", "250000" to "10"), "1.5"),
    CATALUNA(
        marginal("0" to "10", "600000" to "11", "900000" to "12", "1500000" to "13", mean = Mean.CATALAN),
        "1.5",
    ),
    EXTREMADURA(marginal("0" to "8", "360000" to "10", "600000" to "11"), "1.5"),
    GALICIA(fixed("8"), "1.5"),
    LA_RIOJA(fixed("7"), "1"),
    MADRID(fixed("6"), "0.75"),
    MURCIA(fixed("7.75"), "1.5"),
    NAVARRA(fixed("6"), "0.5"),
    PAIS_VASCO(fixed("4"), "0"),
    VALENCIA(
        { base, date ->
            val initial = if (date < VALENCIA_CHANGE) "10" else "9"
            whole(Tax.ITP, base, initial, "1000000" to "11")
        },
        "1.4",
    ),
    CEUTA(cityResale(), "0.5"),
    MELILLA(cityResale(), "0.5");

    private val normalDeedRate = BigDecimal(deedPercent)
    val foral get() = this == NAVARRA || this == PAIS_VASCO
    val city get() = this == CEUTA || this == MELILLA

    fun resale(base: BigDecimal, date: LocalDate): TaxLine {
        checkTariffInput(base, date)
        return transfer(base, date)
    }

    /** First delivery by the developer. In Canarias art. 36 DL 1/2009 sets 1% on IGIC deeds, not 0.75%. */
    fun firstDeed(base: BigDecimal, date: LocalDate): TaxLine {
        checkTariffInput(base, date)
        return when {
            city -> flatDuty(Tax.AJD, base, normalDeedRate, BigDecimal("50"))
            this == MADRID -> whole(Tax.AJD, base, "0.4", "120000" to "0.5", "180000" to "0.75")
            this == BALEARES -> whole(Tax.AJD, base, "1.5", "999999.99" to "2")
            this == VALENCIA && date < VALENCIA_CHANGE -> flatDuty(Tax.AJD, base, BigDecimal("1.5"))
            this == PAIS_VASCO -> exemptDeed(base)
            else -> flatDuty(Tax.AJD, base, normalDeedRate)
        }
    }

    private fun checkTariffInput(base: BigDecimal, date: LocalDate) {
        base.checkMoney()
        require(base.signum() > 0 && date.year == TARIFF_YEAR)
    }
}

// Ley 5/2025, arts. 33–34. A single acquisition, not linked transfers from the same seller.
private val VALENCIA_CHANGE = LocalDate.parse("2026-06-01")

internal fun exemptDeed(base: BigDecimal) = TaxLine(Tax.AJD, base, Method.EXEMPT, null, BigDecimal.ZERO)

private fun fixed(rate: String): (BigDecimal, LocalDate) -> TaxLine =
    { base, _ -> flatDuty(Tax.ITP, base, BigDecimal(rate)) }

private fun cityResale(): (BigDecimal, LocalDate) -> TaxLine =
    { base, _ -> flatDuty(Tax.ITP, base, BigDecimal("6"), BigDecimal("50")) }
