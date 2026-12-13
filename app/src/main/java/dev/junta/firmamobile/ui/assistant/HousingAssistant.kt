package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.alquilerlau.EntryCharges
import dev.junta.firmamobile.alquilerlau.Landlord
import dev.junta.firmamobile.alquilerlau.Lease
import dev.junta.firmamobile.alquilerlau.Use
import dev.junta.firmamobile.alquilerlau.audit
import dev.junta.firmamobile.catastroref.CadastralReference
import dev.junta.firmamobile.catastroref.ParcelLayout
import dev.junta.firmamobile.hipotecacheck.FrenchMortgage
import dev.junta.firmamobile.ibicompra.AnnualIbi
import dev.junta.firmamobile.ibicompra.Calculated
import dev.junta.firmamobile.ibicompra.Ordinance
import dev.junta.firmamobile.ibicompra.Property
import dev.junta.firmamobile.ibicompra.Territory
import dev.junta.firmamobile.suministros.Cups

private const val CADASTRE = "age-direccion-general-del-catastro"
private const val HOUSING = "age-ministerio-de-vivienda-y-agenda-urbana"

internal fun housingTasks() = listOf(
    AssistantTool(
        "alquilerlau", Topic.HOME, S.va_rent, HOUSING,
        listOf(
            date(S.va_signed), choice(S.va_landlord, S.va_person, S.va_company), money(S.va_monthly),
            count(S.va_months), money(S.va_deposit), money(S.va_guarantee), money(S.va_agency),
        ),
        Answers::lease,
    ),
    AssistantTool(
        "hipotecacheck", Topic.HOME, S.va_mortgage, HOUSING,
        listOf(money(S.va_principal), InputField(S.va_tin, Entry.RATE), count(S.va_months_left)),
    ) {
        val plan = FrenchMortgage(amount(S.va_principal), amount(S.va_tin), int(S.va_months_left)).baseline
        Report(listOf(euros(S.va_payment, plan.regularPayment), euros(S.va_interest, plan.totalInterest)))
    },
    AssistantTool(
        "ibicompra", Topic.HOME, S.va_ibi, CADASTRE,
        listOf(
            choice(S.va_property, S.va_urban, S.va_rural), money(S.va_cadastral),
            money(S.va_reduction), InputField(S.va_rate, Entry.RATE),
        ),
        Answers::ibi,
    ),
    AssistantTool("catastroref", Topic.HOME, S.va_parcel, CADASTRE, listOf(secret(S.va_code))) {
        when (val ref = CadastralReference.parse(value(S.va_code))) {
            is CadastralReference -> {
                val kind = if (ref.layout is ParcelLayout.Urban) S.va_urban else S.va_rural
                Report(listOf(Line(S.va_property, localized = kind)), S.va_checksum)
            }
            else -> outcome(S.va_invalid_code)
        }
    },
    AssistantTool(
        "suministros", Topic.HOME, S.va_cups, "age-comision-nacional-de-los-mercados-y-la-competencia-cnmc",
        listOf(secret(S.va_code)),
    ) {
        val supply = Cups.parse(value(S.va_code))
        val assignment = supply?.historicalDistributor
        when {
            supply == null -> outcome(S.va_invalid_code)
            assignment == null -> outcome(S.va_checksum)
            else -> Report(listOf(Line(S.va_distributor, assignment.label)), S.va_checksum)
        }
    },
)

private fun Answers.lease(): Report {
    val owner = if (selected(S.va_landlord, S.va_person)) Landlord.PERSON else Landlord.COMPANY
    val lease = Lease(date(S.va_signed), Use.PRIMARY_HOME, owner, amount(S.va_monthly), int(S.va_months))
    val audit = lease.audit(EntryCharges(amount(S.va_deposit), amount(S.va_guarantee), amount(S.va_agency)))
    val deposit = audit.requiredDeposit ?: return review()
    val lines = buildList {
        add(euros(S.va_required, deposit))
        audit.guaranteeLimit?.let { add(euros(S.va_max_guarantee, it)) }
        audit.agencyLimit?.let { add(euros(S.va_max_agency, it)) }
        add(euros(S.va_upfront, audit.quotedTotal))
    }
    return Report(lines, S.va_check_cost.takeIf { audit.flags.isNotEmpty() })
}

private fun Answers.ibi(): Report {
    val property = if (selected(S.va_property, S.va_urban)) Property.URBAN else Property.RURAL
    val bill = AnnualIbi(Territory.ANDALUCIA, EDITION_YEAR, property, amount(S.va_cadastral), amount(S.va_reduction))
    val estimate = bill.estimate(Ordinance(ratePercent = amount(S.va_rate)))
    val local = (estimate as? Calculated)?.value?.atMunicipalRate ?: return review()
    return Report(listOf(euros(S.va_annual_bill, local.net), euros(S.va_base, local.base)))
}
