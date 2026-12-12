package dev.junta.firmamobile.aeatcalendar

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/**
 * AEAT Calendario del contribuyente 2026, checked 2026-12-12. Edition by year of filing, not tax year.
 * The national calendar already reflects shifted dates. Direct debit uses AEAT's separate calendar,
 * including holidays affecting its IT department. Never apply a device holiday list or subtract N days.
 * A local or regional holiday can affect a specific filing; consult AEAT for the applicable deadline.
 */
internal object AeatCalendar2026 {
    const val YEAR = 2026
    const val VERSION = "2026.12.12-1"
    val revisedAt: Instant = Instant.parse("2026-12-12T11:00:00Z")

    private const val ROOT = "https://sede.agenciatributaria.gob.es/Sede/ayuda/" +
        "calendario-contribuyente/calendario-contribuyente-2026/"
    const val ANNUAL = ROOT + "calendario-anual.html"
    const val DEBIT = ROOT + "plazos-presentacion-autoliquidaciones-domiciliacion-bancaria.html"
    const val HOLIDAYS = ROOT + "recuerde/vencimientos-dias-inhabiles-sabados-festivos.html"
    const val RENTA = ROOT + "recuerde/fechas-campana-renta-patrimonio.html"
    const val RENTA_ORDER = "https://www.boe.es/buscar/doc.php?id=BOE-A-2026-7041"
    val rentaOnlineStart: LocalDate = LocalDate.parse("2026-04-08")

    private data class Row(val periodEnd: YearMonth, val filing: LocalDate, val debit: LocalDate?)

    // Columns: final month of tax period | ordinary filing MM-DD | optional direct debit MM-DD.
    private fun row(period: String, filing: String, debit: String? = null) = Row(
        YearMonth.parse(period),
        LocalDate.parse("$YEAR-$filing"),
        debit?.let { LocalDate.parse("$YEAR-$it") },
    )

    private val monthlyVat = listOf(
        row("2025-12", "01-30", "01-27"),
        row("2026-01", "03-02", "02-25"),
        row("2026-02", "03-30", "03-25"),
        row("2026-03", "04-30", "04-27"),
        row("2026-04", "06-01", "05-27"),
        row("2026-05", "06-30", "06-25"),
        row("2026-06", "07-30", "07-27"),
        row("2026-07", "08-31", "08-26"),
        row("2026-08", "09-30", "09-25"),
        row("2026-09", "10-30", "10-27"),
        row("2026-10", "11-30", "11-25"),
        row("2026-11", "12-30", "12-24"),
    )

    private val monthlyWithholding = listOf(
        row("2025-12", "01-20", "01-15"),
        row("2026-01", "02-20", "02-17"),
        row("2026-02", "03-20", "03-16"),
        row("2026-03", "04-20", "04-15"),
        row("2026-04", "05-20", "05-15"),
        row("2026-05", "06-22", "06-17"),
        row("2026-06", "07-20", "07-15"),
        row("2026-07", "08-20", "08-17"),
        row("2026-08", "09-21", "09-16"),
        row("2026-09", "10-20", "10-15"),
        row("2026-10", "11-20", "11-17"),
        row("2026-11", "12-21", "12-16"),
    )

    // Calendario anual, IVA / 349: July and August are distinct periods even on the same date.
    private val monthlyEu = listOf(
        row("2025-12", "01-30"),
        row("2026-01", "02-20"),
        row("2026-02", "03-20"),
        row("2026-03", "04-20"),
        row("2026-04", "05-20"),
        row("2026-05", "06-22"),
        row("2026-06", "07-20"),
        row("2026-07", "09-21"),
        row("2026-08", "09-21"),
        row("2026-09", "10-20"),
        row("2026-10", "11-20"),
        row("2026-11", "12-21"),
    )

    private val quarterlyVatAndIrpf = listOf(
        row("2025-12", "01-30", "01-27"),
        row("2026-03", "04-20", "04-15"),
        row("2026-06", "07-20", "07-15"),
        row("2026-09", "10-20", "10-15"),
    )

    private val quarterlyWithholding = listOf(
        row("2025-12", "01-20", "01-15"),
        row("2026-03", "04-20", "04-15"),
        row("2026-06", "07-20", "07-15"),
        row("2026-09", "10-20", "10-15"),
    )

    private val quarterlyEu = listOf(
        row("2025-12", "01-30"),
        row("2026-03", "04-20"),
        row("2026-06", "07-20"),
        row("2026-09", "10-20"),
    )

    private fun rows(schedule: AeatSchedule): List<Row> = when (schedule) {
        AeatSchedule.M303_MONTHLY -> monthlyVat
        AeatSchedule.M303_QUARTERLY, AeatSchedule.M130_QUARTERLY -> quarterlyVatAndIrpf
        AeatSchedule.M111_MONTHLY, AeatSchedule.M115_MONTHLY -> monthlyWithholding
        AeatSchedule.M111_QUARTERLY, AeatSchedule.M115_QUARTERLY -> quarterlyWithholding
        AeatSchedule.M349_MONTHLY -> monthlyEu
        AeatSchedule.M349_QUARTERLY -> quarterlyEu
        AeatSchedule.M390 -> listOf(row("2025-12", "01-30"))
        AeatSchedule.M190, AeatSchedule.M180 -> listOf(row("2025-12", "02-02"))
        AeatSchedule.RENTA_100 -> listOf(row("2025-12", "06-30", "06-25"))
    }

    fun deadlines(scope: AeatScope, selection: AeatSelection): List<AeatDeadline> = buildList {
        require(scope == AeatScope.AEAT_GENERAL) { "Only national AEAT general deadlines are covered" }
        val schedule = selection.schedule
        for (row in rows(schedule)) {
            add(AeatDeadline(schedule, row.periodEnd, AeatClosing.FILING, row.filing))
            when (selection.debit) {
                AeatDebit.NONE -> Unit
                AeatDebit.STANDARD -> add(
                    AeatDeadline(schedule, row.periodEnd, AeatClosing.DIRECT_DEBIT, checkNotNull(row.debit)),
                )
                // Orden HAC/277/2026 arts. 7.1 and 13.3: online 8 Apr–30 Jun; only second instalment
                // may be domiciled at filing through 30 Jun. No later changes or model 102 included.
                AeatDebit.RENTA_SECOND_ONLY -> add(
                    AeatDeadline(schedule, row.periodEnd, AeatClosing.RENTA_SECOND_ONLY, row.filing),
                )
            }
        }
    }
}
