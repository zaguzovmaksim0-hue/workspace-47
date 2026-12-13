package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.aeatcalendar.AeatCalendar
import dev.junta.firmamobile.aeatcalendar.AeatClosing
import dev.junta.firmamobile.aeatcalendar.AeatDebit
import dev.junta.firmamobile.aeatcalendar.AeatSchedule
import dev.junta.firmamobile.aeatcalendar.AeatScope
import dev.junta.firmamobile.aeatcalendar.AeatSelection
import dev.junta.firmamobile.aeatcalendar.toIcs
import dev.junta.firmamobile.aeatnrc.NrcReading
import dev.junta.firmamobile.aeatnrc.PrintedField
import dev.junta.firmamobile.aeatnrc.readAeatNrc
import dev.junta.firmamobile.retacuota.RetaBenefit
import dev.junta.firmamobile.retacuota.RetaCuota
import dev.junta.firmamobile.retacuota.RetaIncome
import dev.junta.firmamobile.retacuota.RetaRelief
import dev.junta.firmamobile.retacuota.RetaRequest
import dev.junta.firmamobile.retacuota.RetaResult
import dev.junta.firmamobile.retacuota.RetaScope
import dev.junta.firmamobile.verifactuchain.HuellaTotals
import dev.junta.firmamobile.verifactuchain.InvoiceId
import dev.junta.firmamobile.verifactuchain.InvoiceType
import dev.junta.firmamobile.verifactuchain.huella
import dev.junta.firmamobile.verifactuchain.validHuella
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.Year
import java.util.Locale

private const val AEAT = "aeat-sede"
private const val MONTH_COUNT = 12
private val year = Year.of(EDITION_YEAR)
private val schedules = mapOf(
    S.va_303 to AeatSchedule.M303_QUARTERLY, S.va_130 to AeatSchedule.M130_QUARTERLY,
    S.va_111 to AeatSchedule.M111_QUARTERLY, S.va_115 to AeatSchedule.M115_QUARTERLY,
    S.va_100 to AeatSchedule.RENTA_100,
)

internal fun taxTasks() = listOf(
    AssistantTool(
        "aeatcalendar", Topic.TAX, S.va_aeat_dates, AEAT,
        listOf(InputField(S.va_model, Entry.CHOICE, schedules.keys.toList()), choice(S.va_debit, S.va_yes, S.va_no)),
        Answers::calendar,
    ),
    AssistantTool("aeatmodelos", Topic.TAX, S.va_models, AEAT, modelFields(), Answers::model),
    AssistantTool("aeatnrc", Topic.TAX, S.va_nrc, AEAT, listOf(InputField(S.va_receipt, Entry.RECEIPT)), Answers::nrc),
    AssistantTool(
        "retacuota", Topic.TAX, S.va_reta, "tgss-importass",
        listOf(
            money(S.va_irpf_net), money(S.va_contributions), money(S.va_prior_paid), money(S.va_refunded),
            money(S.va_fixed_base), choice(S.va_full_cover, S.va_yes, S.va_no),
        ),
        Answers::reta,
    ),
    AssistantTool(
        "verifactuchain", Topic.TAX, S.va_fingerprint, AEAT,
        listOf(
            choice(S.va_invoice, S.va_f1, S.va_f2), secret(S.va_issuer), secret(S.va_serial), date(S.va_issued),
            InputField(S.va_generated, Entry.WORD), money(S.va_vat), money(S.va_total),
            choice(S.va_first, S.va_yes, S.va_no), secret(S.va_previous).copy(onlyFor = S.va_first to S.va_no),
            secret(S.va_record_hash),
        ),
        Answers::fingerprint,
    ),
    AssistantTool(
        "formcatalog", Topic.TAX, S.va_directory, AEAT,
        listOf(choice(S.va_find, S.va_postal, S.va_activity), InputField(S.va_lookup, Entry.WORD)),
        Answers::directory,
    ),
)

private fun Answers.calendar(): Report {
    val debit = if (selected(S.va_debit, S.va_yes)) AeatDebit.STANDARD else AeatDebit.NONE
    val selection = AeatSelection(schedules.getValue(int(S.va_model)), debit)
    val schedule = AeatCalendar(
        AeatScope.AEAT_GENERAL, setOf(selection), year.atDay(1), year.atMonth(MONTH_COUNT).atEndOfMonth(),
    )
    if (schedule.deadlines.isEmpty()) return review()
    val lines = schedule.deadlines.map { entry ->
        val label = if (entry.closing == AeatClosing.FILING) S.va_file else S.va_debit_by
        Line(label, entry.periodLabel + "  ·  " + displayDate(entry.date))
    }
    return Report(lines, calendar = schedule.toIcs().decodeToString())
}

private fun Answers.nrc(): Report {
    val candidate = readAeatNrc(value(S.va_receipt))
    if (candidate !is NrcReading.Candidate) return outcome(S.va_invalid_code, S.va_nrc_scope)
    val info = candidate.fields
    return Report(
        buildList {
            add(Line(S.va_shape))
            (info.model as? PrintedField.Value)?.let { add(Line(S.va_model, it.value)) }
            (info.year as? PrintedField.Value)?.let { add(Line(S.va_year, it.value.toString())) }
            (info.period as? PrintedField.Value)?.let { add(Line(S.va_period, it.value)) }
            (info.amountCents as? PrintedField.Value)?.let { add(euros(S.va_total, BigDecimal.valueOf(it.value, 2))) }
        },
        S.va_nrc_scope,
    )
}

private fun Answers.reta(): Report {
    require(selected(S.va_full_cover, S.va_yes))
    val income = RetaIncome.Direct(
        amount(S.va_irpf_net), amount(S.va_contributions), amount(S.va_prior_paid), amount(S.va_refunded),
    )
    val request = RetaRequest(
        RetaScope.SPAIN_COMMON_FULL_COVERAGE, year.atDay(1), year.atMonth(MONTH_COUNT).atEndOfMonth(),
        income, List(MONTH_COUNT) { amount(S.va_fixed_base) }, RetaRelief(RetaBenefit.NONE, 0),
    )
    val estimate = RetaCuota.estimate(request)
    if (estimate !is RetaResult.Estimate) return review()
    return Report(listOf(euros(S.va_reviewed, estimate.reviewedTotal), euros(S.va_balance, estimate.balance)))
}

/** Match against the printed hash only; do not normalize away invoice decimal precision. */
private fun Answers.fingerprint(): Report {
    val type = if (selected(S.va_invoice, S.va_f1)) InvoiceType.F1 else InvoiceType.F2
    val invoice = InvoiceId(value(S.va_issuer).uppercase(Locale.ROOT), value(S.va_serial), date(S.va_issued))
    val at = OffsetDateTime.parse(value(S.va_generated))
    require(invoice.issued <= at.toLocalDate() && at.toInstant() <= now)
    val previous = if (selected(S.va_first, S.va_yes)) null else value(S.va_previous).uppercase(Locale.ROOT)
    val totals = HuellaTotals(type, value(S.va_vat).replace(',', '.'), value(S.va_total).replace(',', '.'))
    val recorded = value(S.va_record_hash).uppercase(Locale.ROOT)
    require(validHuella(recorded))
    return if (huella(invoice, at, previous, totals) == recorded) outcome(S.va_same_hash) else outcome(S.va_other_hash)
}
