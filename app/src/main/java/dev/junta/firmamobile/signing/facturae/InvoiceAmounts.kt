package dev.junta.firmamobile.signing.facturae

import dev.junta.firmamobile.signing.facturae.FacturaeInvoice.Totals
import java.math.BigDecimal
import java.math.RoundingMode

private const val VAT = "01"
private const val IRPF = "04"
private val unit = Regex("0[1-9]|[12][0-9]|3[0-5]")

/** Scope is the common simple case: one IVA rate and optionally one IRPF rate per line. */
private class Tax(val rate: BigDecimal, val base: BigDecimal, val amount: BigDecimal)

private class Line(val gross: BigDecimal, val vat: Tax, val withheld: Tax?)

internal fun InvoiceFields.amounts(expected: BigDecimal): Totals {
    val outputs = section("TaxesOutputs") { repeated("Tax") { tax(VAT) } }
    val withheld = if (has("TaxesWithheld")) {
        section("TaxesWithheld") { repeated("Tax") { tax(IRPF) } }
    } else {
        emptyList()
    }
    val totals = section("InvoiceTotals") {
        val gross = number("TotalGrossAmount").toBigDecimal()
        if (has("TotalGeneralDiscounts")) equal(BigDecimal.ZERO, number("TotalGeneralDiscounts"))
        if (has("TotalGeneralSurcharges")) equal(BigDecimal.ZERO, number("TotalGeneralSurcharges"))
        val base = number("TotalGrossAmountBeforeTaxes")
        val vat = number("TotalTaxOutputs")
        val retained = number("TotalTaxesWithheld")
        val total = number("InvoiceTotal")
        equal(gross, base)
        equal(outputs.sumOf(Tax::amount), vat)
        equal(withheld.sumOf(Tax::amount), retained)
        equal(gross + vat.toBigDecimal() - retained.toBigDecimal(), total)
        equal(expected, total)
        equal(expected, number("TotalOutstandingAmount"))
        equal(expected, number("TotalExecutableAmount"))
        Totals(base, vat, retained, total)
    }
    val lines = section("Items") { repeated("InvoiceLine") { line() } }
    equal(lines.sumOf(Line::gross), totals.base)
    reconcile(outputs, lines.map(Line::vat))
    reconcile(withheld, lines.mapNotNull(Line::withheld))
    return totals
}

private fun InvoiceFields.line(): Line {
    text("ItemDescription", InvoiceFields.DESCRIPTION)
    val quantity = number("Quantity", InvoiceFields.QUANTITY).toBigDecimal()
    require(quantity.signum() > 0)
    if (has("UnitOfMeasure")) require(text("UnitOfMeasure").matches(unit))
    val price = number("UnitPriceWithoutTax", InvoiceFields.LINE).toBigDecimal()
    val cost = number("TotalCost", InvoiceFields.LINE).toBigDecimal()
    val gross = number("GrossAmount", InvoiceFields.LINE).toBigDecimal()
    require((quantity * price).compareTo(cost) == 0 && cost.compareTo(gross) == 0)
    val irpf = if (has("TaxesWithheld")) section("TaxesWithheld") { section("Tax") { tax(IRPF) } } else null
    val vat = section("TaxesOutputs") { section("Tax") { tax(VAT) } }
    require(gross.compareTo(vat.base) == 0 && (irpf == null || gross.compareTo(irpf.base) == 0))
    return Line(gross, vat, irpf)
}

private fun InvoiceFields.tax(type: String): Tax {
    expect("TaxTypeCode", type)
    val rate = number("TaxRate").toBigDecimal().stripTrailingZeros()
    val base = amount("TaxableBase")
    val amount = amount("TaxAmount")
    val computed = (base * rate).movePointLeft(InvoiceFields.MONEY)
    val scale = maxOf(InvoiceFields.MONEY, amount.scale())
    require(computed.setScale(scale, RoundingMode.HALF_UP).compareTo(amount) == 0)
    return Tax(rate, base, amount)
}

private fun reconcile(rows: List<Tax>, lines: List<Tax>) {
    val byRate = lines.groupBy(Tax::rate)
    require(rows.size == byRate.size && rows.map(Tax::rate).toSet() == byRate.keys)
    rows.forEach { row ->
        val parts = byRate.getValue(row.rate)
        require(parts.sumOf(Tax::base).compareTo(row.base) == 0)
        require(parts.sumOf(Tax::amount).compareTo(row.amount) == 0)
    }
}

private fun equal(expected: BigDecimal, value: String) = require(expected.compareTo(value.toBigDecimal()) == 0)
