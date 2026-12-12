package dev.junta.firmamobile.verifactuchain

import java.math.BigDecimal
import java.math.RoundingMode

internal data class SystemUsage(
    val verifactuOnly: Boolean,
    val multiCapable: Boolean,
    val shared: Boolean,
) {
    init {
        require(!shared || multiCapable)
    }
}

private const val SYSTEM_NAME_LIMIT = 30
private const val VERSION_LIMIT = 50
private const val INSTALLATION_LIMIT = 100
private val systemCode = Regex("[A-Z0-9]{2}")

/** Caller-supplied facts about the system, not a declaration of conformity by this app. */
internal data class BillingSystem(
    val producer: Taxpayer,
    val name: String,
    val code: String,
    val version: String,
    val installation: String,
    val usage: SystemUsage,
) : FiscalValue() {
    init {
        require(systemCode.matches(code))
        requireText(name, SYSTEM_NAME_LIMIT)
        requireText(version, VERSION_LIMIT)
        requireText(installation, INSTALLATION_LIMIT)
    }
}

internal data class BillingProfile(val issuer: Taxpayer, val system: BillingSystem) : FiscalValue()

internal enum class VatRate(val percent: String) {
    STANDARD("21.00"),
    REDUCED("10.00"),
    SUPER_REDUCED("4.00"),
}

private val money = Regex("""(?:0|[1-9][0-9]{0,11})(?:\.[0-9]{1,2})?""")
private const val CENTS = 2
private const val MONEY_LENGTH = 15
private val simplifiedLimit = BigDecimal("400.00")
private val largeInvoiceThreshold = BigDecimal("100000000.00")

private fun euros(value: String): BigDecimal {
    require(value.length <= MONEY_LENGTH && money.matches(value))
    return BigDecimal(value).setScale(CENTS)
}

/**
 * Single positive domestic IVA line (01/01/S1), no withholding, surcharges or conversion.
 * RD 1007/2023 art. 10.2; AEAT Validaciones 1.2.2 §3.1.3.15–17. Exact cent equality
 * is intentionally stricter than the service tolerances. Round only the computed tax.
 */
internal class VatLine(
    currency: String,
    base: String,
    val rate: VatRate,
    quota: String,
    total: String,
) : FiscalValue() {
    val base = euros(base)
    val quota = euros(quota)
    val total = euros(total)
    val macrodato get() = total >= largeInvoiceThreshold

    init {
        require(currency == "EUR" && this.base.signum() > 0)
        val tax = this.base.multiply(BigDecimal(rate.percent)).movePointLeft(CENTS)
        require(this.quota == tax.setScale(CENTS, RoundingMode.HALF_UP))
        require(this.total == this.base + this.quota)
    }
}

internal sealed class InvoiceEvent : FiscalValue() {
    abstract val id: InvoiceId
}

private const val DESCRIPTION_LIMIT = 500

/**
 * F1 with exactly one named recipient or ordinary F2 without a recipient up to €400.
 * Caller must establish domestic eligibility (RD 1619/2012 art. 4) and assign series/numbers.
 * No exception thresholds, substitutions, corrections or resubmissions.
 */
internal data class Alta(
    override val id: InvoiceId,
    val type: InvoiceType,
    val recipient: Taxpayer?,
    val description: String,
    val line: VatLine,
) : InvoiceEvent() {
    init {
        requireText(description, DESCRIPTION_LIMIT)
        when (type) {
            InvoiceType.F1 -> require(recipient != null && recipient.nif != id.issuerNif)
            InvoiceType.F2 -> require(recipient == null && line.total <= simplifiedLimit)
        }
    }

    val totals = HuellaTotals(type, line.quota.toPlainString(), line.total.toPlainString())
}

internal data class Anulacion(override val id: InvoiceId) : InvoiceEvent()
