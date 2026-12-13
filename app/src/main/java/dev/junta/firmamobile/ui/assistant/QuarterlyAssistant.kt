package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.aeatmodelos.Activity
import dev.junta.firmamobile.aeatmodelos.Calculation
import dev.junta.firmamobile.aeatmodelos.Compensation
import dev.junta.firmamobile.aeatmodelos.IncomeMethod
import dev.junta.firmamobile.aeatmodelos.IncomeRequest
import dev.junta.firmamobile.aeatmodelos.IncomeScope
import dev.junta.firmamobile.aeatmodelos.Jurisdiction
import dev.junta.firmamobile.aeatmodelos.Modelo130
import dev.junta.firmamobile.aeatmodelos.Modelo303
import dev.junta.firmamobile.aeatmodelos.PreviousIncome
import dev.junta.firmamobile.aeatmodelos.Quarter
import dev.junta.firmamobile.aeatmodelos.UseCredit
import dev.junta.firmamobile.aeatmodelos.VatEntry
import dev.junta.firmamobile.aeatmodelos.VatRequest
import dev.junta.firmamobile.aeatmodelos.VatScope
import dev.junta.firmamobile.aeatmodelos.YearToDate
import dev.junta.firmamobile.formcatalog.ActivityBook
import dev.junta.firmamobile.formcatalog.ActivityCatalog
import dev.junta.firmamobile.formcatalog.ActivityLevel
import dev.junta.firmamobile.formcatalog.FormCatalogSources
import dev.junta.firmamobile.formcatalog.postalPrefixFor

private const val MAX_SUGGESTIONS = 6
private val period = Quarter(EDITION_YEAR, 1)
private val territory = Jurisdiction.COMMON_MAINLAND_OR_BALEARICS

internal fun modelFields(): List<InputField> {
    val income = listOf(
        choice(S.va_business, S.va_yes, S.va_no),
        money(S.va_income), money(S.va_costs), money(S.va_irpf), money(S.va_net_previous),
    )
    val vat = listOf(
        choice(S.va_general_vat, S.va_yes, S.va_no),
        money(S.va_sale_base), count(S.va_sales_rate), money(S.va_sales_tax),
        money(S.va_purchase_base), count(S.va_buy_rate), money(S.va_buy_tax),
    )
    return listOf(choice(S.va_model, S.va_130, S.va_303)) +
        income.map { it.copy(onlyFor = S.va_model to S.va_130) } +
        vat.map { it.copy(onlyFor = S.va_model to S.va_303) }
}

internal fun Answers.model(): Report {
    val result = if (selected(S.va_model, S.va_130)) incomeTax() else valueAddedTax()
    if (result !is Calculation.Estimate) return review()
    return Report(listOf(euros(S.va_to_pay, result.toPay), euros(S.va_credit, result.pendingCredit)))
}

private fun Answers.incomeTax(): Calculation {
    require(selected(S.va_business, S.va_yes))
    val ytd = YearToDate(amount(S.va_income), amount(S.va_costs), amount(S.va_irpf))
    val request = IncomeRequest(
        period, territory, IncomeScope.SINGLE_SECTION_I_STANDARD, IncomeMethod.Normal, Activity.Business,
        ytd, PreviousIncome(amount(S.va_net_previous), emptyList()),
    )
    return Modelo130.estimate(request)
}

private fun Answers.valueAddedTax(): Calculation {
    require(selected(S.va_general_vat, S.va_yes))
    fun invoice(base: Int, rate: Int, tax: Int): List<VatEntry> {
        val entry = VatEntry(amount(base), int(rate), amount(tax))
        return if (entry.base.signum() == 0 && entry.quota.signum() == 0 && entry.percent == 0) {
            emptyList()
        } else {
            listOf(entry)
        }
    }
    val request = VatRequest(
        period, territory, VatScope.ORDINARY_DOMESTIC_NO_REFUND,
        invoice(S.va_sale_base, S.va_sales_rate, S.va_sales_tax),
        invoice(S.va_purchase_base, S.va_buy_rate, S.va_buy_tax),
        Compensation(period.end().plusDays(1), UseCredit.DEFER, emptyList()),
    )
    return Modelo303.estimate(request)
}

internal fun Answers.directory(): Report {
    val query = value(S.va_lookup)
    return if (selected(S.va_find, S.va_postal)) postal(query) else activities(query)
}

private fun postal(query: String): Report {
    val prefix = postalPrefixFor(query) ?: return outcome(S.va_invalid_code)
    return Report(
        listOf(
            Line(S.va_province, prefix.province + " · " + prefix.autonomy),
            Line(S.va_source, FormCatalogSources.POSTAL),
        ),
    )
}

private fun activities(query: String): Report {
    val matches = ActivityCatalog.search(query, limit = MAX_SUGGESTIONS)
    if (matches.isEmpty()) return outcome(S.va_no_results)
    val lines = matches.map { row ->
        val level = when (row.level) {
            ActivityLevel.CLASS -> S.va_class
            ActivityLevel.GROUP -> S.va_activity_group
            ActivityLevel.HEADING -> S.va_heading
            ActivityLevel.INFORMATIONAL_HEADING -> S.va_info_heading
        }
        val book = when (row.book) {
            ActivityBook.CNAE_2009 -> S.va_cnae
            ActivityBook.IAE_BUSINESS -> S.va_industry
            ActivityBook.IAE_PROFESSIONAL -> S.va_professional
            ActivityBook.IAE_ARTISTIC -> S.va_artistic
        }
        Line(book, row.code + " · " + row.label, level)
    }
    return Report(lines + matches.map { it.book.source }.distinct().map { Line(S.va_source, it) })
}
