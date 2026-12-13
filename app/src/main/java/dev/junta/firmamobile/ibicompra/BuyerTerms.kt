package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal

/** Standard is the ordinary estimate, not an eligibility assessment. Use Other for unresolved cases. */
internal sealed interface Terms {
    data object Standard : Terms
    data object AndalusianMainHome : Terms
    data object AndalusiaUnder35 : Terms
    data object Other : Terms

    /**
     * One buyer with documented habitual use, no other home or timely disposal, all certificates
     * and (for 3%) timely declaration. Confirm AJD eligibility independently, never infer it from IGIC.
     */
    data class CanaryMainHome(val qualification: CanaryQualification, val stamp: CanaryStamp) : Terms
}

// Canary DL 1/2025 art. 38.Dos/Cuatro. The caps relate to consideration, not the AJD reference.
internal enum class CanaryQualification(limit: String, rate: String) {
    HABITUAL_ONLY("200000", "5"),
    ARTICLE_38_DOS("200000", "3"),
    LARGE_FAMILY_GENERAL("300000", "3"),
    LARGE_FAMILY_SPECIAL("400000", "3");

    val maximum = BigDecimal(limit)
    val igicPercent = BigDecimal(rate)
}

// DL 1/2009 arts. 36–37: additional conditions for the 0.40% deed rate.
internal enum class CanaryStamp(rate: String) {
    ORDINARY("1"),
    CONFIRMED_REDUCED("0.40");

    val percent = BigDecimal(rate)
}

// Andalucía Ley 5/2021 arts. 43.1.a/b and 50.1.a/b: habitual use and age verified by caller.
internal fun Terms.appliesTo(purchase: HomePurchase, base: BigDecimal): Boolean = when (this) {
    Terms.Standard -> true
    Terms.Other -> false
    Terms.AndalusianMainHome, Terms.AndalusiaUnder35 ->
        purchase.territory == Territory.ANDALUCIA && base <= BigDecimal("150000") &&
            (purchase.sale == Sale.RESALE || purchase.sale == Sale.FIRST_DELIVERY)
    is Terms.CanaryMainHome ->
        purchase.territory == Territory.CANARIAS && purchase.sale == Sale.FIRST_DELIVERY &&
            purchase.price <= qualification.maximum
}
