package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.apostilla.DocumentForSpain
import dev.junta.firmamobile.apostilla.DocumentForm
import dev.junta.firmamobile.apostilla.Route
import dev.junta.firmamobile.apostilla.SnapshotMode
import dev.junta.firmamobile.apostilla.Subject
import dev.junta.firmamobile.apostilla.prepareForSpain
import dev.junta.firmamobile.arraigoforms.ArraigoScope
import dev.junta.firmamobile.arraigoforms.Arrangement
import dev.junta.firmamobile.arraigoforms.Check
import dev.junta.firmamobile.arraigoforms.Checklist
import dev.junta.firmamobile.arraigoforms.Contract
import dev.junta.firmamobile.arraigoforms.WorkPlan
import dev.junta.firmamobile.arraigoforms.employment
import dev.junta.firmamobile.exforms.CardIssue
import dev.junta.firmamobile.exforms.Ex17
import dev.junta.firmamobile.exforms.ExIssue
import dev.junta.firmamobile.exforms.Filing
import dev.junta.firmamobile.exforms.Permit
import dev.junta.firmamobile.exforms.PoliceItem
import dev.junta.firmamobile.exforms.checkCard
import dev.junta.firmamobile.padronkit.Housing
import dev.junta.firmamobile.padronkit.PadronStep
import dev.junta.firmamobile.padronkit.Residents
import dev.junta.firmamobile.padronkit.padronChecklist
import dev.junta.firmamobile.tietimeline.Estimate
import dev.junta.firmamobile.tietimeline.Procedure
import dev.junta.firmamobile.tietimeline.ResidenceTimeline

private const val MIGRATION = "age-ministerio-de-inclusion-seguridad-social-y-migraciones"
private const val FOREIGN = "age-ministerio-de-asuntos-exteriores-union-europea-y-cooperacion"
private const val MINUTES = 60
private const val WEEK = 168

internal fun residenceTasks() = listOf(
    AssistantTool(
        "tietimeline", Topic.RESIDENCE, S.va_tie, MIGRATION,
        listOf(choice(S.va_kind, S.va_employee, S.va_self, S.va_nonprofit), date(S.va_expiry)),
        Answers::renewal,
    ),
    AssistantTool(
        "arraigoforms", Topic.RESIDENCE, S.va_arraigo, MIGRATION,
        listOf(count(S.va_weekly), count(S.va_contract_days)), Answers::contract,
    ),
    AssistantTool(
        "exforms", Topic.RESIDENCE, S.va_ex, "age-cuerpo-nacional-de-policia",
        listOf(
            choice(S.va_issue, S.va_initial, S.va_renewed, S.va_duplicate),
            choice(S.va_permit, S.va_new_grant, S.va_renewal, S.va_long_term, S.va_unsure),
        ),
        Answers::card,
    ),
    AssistantTool(
        "apostilla", Topic.RESIDENCE, S.va_apostille, FOREIGN,
        listOf(
            InputField(S.va_country, Entry.WORD), choice(S.va_doc, S.va_birth, S.va_marriage, S.va_death),
            date(S.va_filing),
        ),
        Answers::legalisation,
    ),
    AssistantTool(
        "padronkit", Topic.RESIDENCE, S.va_padron, "age-instituto-nacional-de-estadistica-ine",
        listOf(
            choice(S.va_housing, S.va_owned, S.va_rented, S.va_room, S.va_hosted),
            choice(S.va_resident, S.va_title, S.va_no_title, S.va_none, S.va_unsure),
        ),
        Answers::checklist,
    ),
)

private fun Answers.renewal(): Report {
    val kind = when (int(S.va_kind)) {
        S.va_employee -> Procedure.EMPLOYEE_RENEWAL
        S.va_self -> Procedure.SELF_EMPLOYED_RENEWAL
        else -> Procedure.NON_LUCRATIVE_RENEWAL
    }
    val window = ResidenceTimeline.filingWindow(kind, date(S.va_expiry))
    if (window !is Estimate) return review()
    return Report(
        listOf(onDay(S.va_opens, window.value.opens), onDay(S.va_late, window.value.nominalLastDay)),
        S.va_expiry_warning,
    )
}

private fun Answers.contract(): Report {
    val hours = int(S.va_weekly)
    val days = int(S.va_contract_days)
    require(hours in 1..WEEK && days > 0)
    val plan = WorkPlan(listOf(Contract(1, hours * MINUTES, days, null, null)), Arrangement.ONE)
    val facts = Checklist().apply { employment(plan) }.result()
    fun result(rule: Check) = when (rule) {
        in facts.missing -> S.va_short
        in facts.unconfirmed -> S.va_review
        else -> S.va_threshold
    }
    val note = if (today > ArraigoScope.checkedThrough || today < ArraigoScope.appliesFrom) {
        S.va_projection
    } else {
        S.va_arraigo_scope
    }
    return Report(
        listOf(Line(S.va_weekly, localized = result(Check.HOURS)), Line(S.va_days, localized = result(Check.DURATION))),
        note,
    )
}

private fun Answers.card(): Report {
    val issue = when (int(S.va_issue)) {
        S.va_initial -> CardIssue.FIRST
        S.va_renewed -> CardIssue.RENEWAL
        else -> CardIssue.DUPLICATE
    }
    val permit = when (int(S.va_permit)) {
        S.va_new_grant -> Permit.ORDINARY_INITIAL
        S.va_renewal -> Permit.ORDINARY_RENEWED
        S.va_long_term -> Permit.LONG_TERM
        else -> Permit.OTHER_OR_UNKNOWN
    }
    val issues = mutableSetOf<ExIssue>()
    val suggestion = issues.checkCard(Ex17(setOf(issue), permit, Filing.POLICE_IN_PERSON))
    return when {
        issues.isNotEmpty() -> outcome(S.va_mismatch)
        suggestion is PoliceItem -> Report(listOf(Line(S.va_annex, suggestion.annex)))
        else -> review()
    }
}

private fun Answers.legalisation(): Report {
    val subject = when (int(S.va_doc)) {
        S.va_birth -> Subject.BIRTH
        S.va_marriage -> Subject.MARRIAGE
        else -> Subject.DEATH
    }
    val document = DocumentForSpain(value(S.va_country), subject, DocumentForm.SEALED_REGISTRY)
    val plan = prepareForSpain(document, date(S.va_filing), SnapshotMode.PROJECT_KNOWN_RULES)
    val route = when (plan.authentication.route) {
        Route.APOSTILLE -> S.va_hague
        Route.DIPLOMATIC -> S.va_diplomatic
        Route.EXEMPT -> S.va_exempt
        Route.UNKNOWN -> S.va_review
    }
    return outcome(route, if (plan.projection) S.va_projection else S.va_translate)
}

private val documents = mapOf(
    PadronStep.HABITUAL_ADDRESS to S.va_address,
    PadronStep.CHECK_LOCAL_FORM to S.va_local,
    PadronStep.IDENTITY to S.va_id_document,
    PadronStep.PROPERTY to S.va_deed,
    PadronStep.LEASE_AND_RECEIPT to S.va_lease,
    PadronStep.ROOM_CONTRACT to S.va_room,
    PadronStep.CHECK_HOLDER to S.va_consent,
    PadronStep.CHECK_OCCUPANCY to S.va_occupancy,
    PadronStep.REGISTERED_ADULT to S.va_adult_consent,
    PadronStep.ALTERNATIVE_EVIDENCE to S.va_other_proof,
)

private fun Answers.checklist(): Report {
    val housing = when (int(S.va_housing)) {
        S.va_owned -> Housing.OWNER
        S.va_rented -> Housing.HOME_TENANT
        S.va_room -> Housing.ROOM_WITH_CONTRACT
        else -> Housing.HOSTED
    }
    val residents = when (int(S.va_resident)) {
        S.va_title -> Residents.ADULT_WITH_TITLE
        S.va_no_title -> Residents.ADULT_WITHOUT_TITLE
        S.va_none -> Residents.NONE
        else -> Residents.UNKNOWN
    }
    return Report(padronChecklist(housing, residents).map { Line(documents[it] ?: S.va_review) })
}
