package dev.junta.firmamobile.bajamedica

import java.time.DayOfWeek
import java.time.LocalDate

enum class ParteKind { BAJA, CONFIRMACION, ALTA }

/**
 * Standard SPS/mutua workflow in the first 365 days. No diagnoses, submissions or checks of receipt.
 * RD 625/2014 art. 7 as amended by RD 1060/2022, effective 1 April 2023:
 * https://www.boe.es/buscar/act.php?id=BOE-A-2014-7684#a7
 */
class MedicalReport(
    val kind: ParteKind,
    val issued: LocalDate,
    val processDay: Int,
    val inssReceipt: LocalDate? = null,
    val companyReceipt: LocalDate? = null
) {
    init {
        require(processDay in 1..INSS_REVIEW)
        require(issued >= ELECTRONIC_SINCE)
        val dates = listOfNotNull(issued, inssReceipt, companyReceipt)
        require(dates == dates.sorted() && dates.last().year <= LAST_SAFE_YEAR)
    }

    /**
     * Supply applicable public holidays (weekends already excluded). The duty is immediate;
     * these are outer limits, never assumed receipt dates. Only a baja triggers company RED data.
     */
    fun deadlines(holidays: Set<LocalDate>, redRequired: Boolean): ElectronicRoute {
        require(holidays.size <= MAX_HOLIDAYS)
        val calendar = holidays.toHashSet()
        val needsReturn = kind == ParteKind.BAJA && redRequired
        return ElectronicRoute(
            issued.afterBusinessDays(1, calendar),
            inssReceipt?.afterBusinessDays(1, calendar),
            if (needsReturn) companyReceipt?.afterBusinessDays(RED_DAYS, calendar) else null
        )
    }
}

/** The worker keeps a copy. This does not waive any separate duty to notify an absence. */
class ElectronicRoute internal constructor(
    val providerToInssBy: LocalDate,
    val inssToCompanyBy: LocalDate?,
    val companyToRedBy: LocalDate?
) {
    val employeeDeliversCopy: Boolean = false
}

private fun LocalDate.afterBusinessDays(count: Int, holidays: Set<LocalDate>): LocalDate {
    var day = this
    var left = count
    while (left > 0) {
        day = day.plusDays(1)
        if (day.dayOfWeek < DayOfWeek.SATURDAY && day !in holidays) left--
    }
    return day
}

private val ELECTRONIC_SINCE = LocalDate.parse("2023-04-01")
private const val RED_DAYS = 3
private const val MAX_HOLIDAYS = 366
