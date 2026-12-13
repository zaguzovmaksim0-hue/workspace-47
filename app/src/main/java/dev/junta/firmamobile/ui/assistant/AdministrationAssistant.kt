package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.apoderamiento.PowerExpiry
import dev.junta.firmamobile.dehu.DehuClock
import dev.junta.firmamobile.dehu.DehuNotice
import dev.junta.firmamobile.dehu.DehuRoute
import dev.junta.firmamobile.dehu.DehuState
import dev.junta.firmamobile.dehu.DehuTimeline
import dev.junta.firmamobile.dgt.DgtChoice
import dev.junta.firmamobile.dgt.DgtEstimate
import dev.junta.firmamobile.dgt.DgtFine
import dev.junta.firmamobile.dgt.DgtSeverity
import dev.junta.firmamobile.dgt.assessDgtNotice
import dev.junta.firmamobile.puntosdgt.InitialCredit
import dev.junta.firmamobile.puntosdgt.PointOpening
import dev.junta.firmamobile.puntosdgt.PuntosDgt
import dev.junta.firmamobile.spainid.SpainIdCheck
import dev.junta.firmamobile.spainid.SpainIdKind
import java.time.OffsetDateTime

private const val DGT = "dgt-sede"
private const val CITIZEN = "age-mi-carpeta-ciudadana"
private const val REGISTER = "age-pag-reg"
private val identifiers = mapOf(
    S.va_dni to SpainIdKind.DNI, S.va_nie to SpainIdKind.NIE, S.va_cif to SpainIdKind.ENTITY_NIF,
    S.va_nuss to SpainIdKind.NUSS, S.va_iban to SpainIdKind.ES_IBAN, S.va_nrc_id to SpainIdKind.AEAT_NRC,
)

internal fun administrationTasks() = listOf(
    AssistantTool(
        "dgt", Topic.ADMIN, S.va_fine, DGT,
        listOf(
            date(S.va_notice), money(S.va_amount), choice(S.va_offence, S.va_minor, S.va_serious, S.va_unsure),
        ) + placeFields(),
        Answers::traffic,
    ),
    AssistantTool(
        "puntosdgt", Topic.ADMIN, S.va_licence, DGT,
        listOf(choice(S.va_credit_start, S.va_novice, S.va_twelve), date(S.va_start), date(S.va_asof)),
        Answers::points,
    ),
    AssistantTool(
        "habiles", Topic.ADMIN, S.va_deadlines, REGISTER,
        listOf(
            date(S.va_event), count(S.va_length),
            choice(S.va_unit, S.va_working, S.va_natural, S.va_months, S.va_years),
        ) + placeFields(),
        Answers::deadline,
    ),
    AssistantTool(
        "silencio", Topic.ADMIN, S.va_silence, CITIZEN,
        listOf(
            date(S.va_registered), choice(S.va_action, S.va_alzada, S.va_reposicion),
            choice(S.va_no_changes, S.va_yes, S.va_no),
        ) + placeFields(),
        Answers::silence,
    ),
    AssistantTool(
        "recursos", Topic.ADMIN, S.va_appeal, REGISTER,
        listOf(date(S.va_notice), choice(S.va_stage, S.va_alzada, S.va_reposicion, S.va_unsure)) + placeFields(),
        Answers::appeal,
    ),
    AssistantTool(
        "dehu", Topic.ADMIN, S.va_notice_time, CITIZEN,
        listOf(
            choice(S.va_electronic, S.va_required_notice, S.va_chosen, S.va_unsure),
            choice(S.va_clock, S.region_madrid, S.region_canary_islands), InputField(S.va_available, Entry.WORD),
        ),
        Answers::notification,
    ),
    AssistantTool(
        "apoderamiento", Topic.ADMIN, S.va_power, CITIZEN,
        listOf(date(S.va_checked), date(S.va_expiry)), Answers::power,
    ),
    AssistantTool(
        "spainid", Topic.ADMIN, S.va_ids, CITIZEN,
        listOf(InputField(S.va_kind_id, Entry.CHOICE, identifiers.keys.toList()), secret(S.va_code)), Answers::checkId,
    ),
)

private fun Answers.traffic(): Report {
    val severity = when (int(S.va_offence)) {
        S.va_minor -> DgtSeverity.MINOR
        S.va_serious -> DgtSeverity.SERIOUS
        else -> null
    }
    val fine = DgtFine(amount(S.va_amount), requireNotNull(severity))
    val calendar = places()
    val plan = assessDgtNotice(fine, date(S.va_notice), today, DgtChoice.UNDECIDED) { day ->
        if (day.year in EDITION_YEAR..EDITION_YEAR + 1) !calendar.isClosed(day) else null
    }
    if (plan !is DgtEstimate.Calculated) return review()
    return Report(
        buildList {
            add(onDay(S.va_limit, plan.value.deadline.lastDay))
            plan.value.reducedPayment?.let { add(euros(S.va_reduced, it)) }
        },
        if (plan.value.reducedPayment == null) S.va_review else S.va_allegations,
    )
}

private fun Answers.points(): Report {
    val credit = if (selected(S.va_credit_start, S.va_novice)) InitialCredit.NOVICE else InitialCredit.TWELVE
    val plan = PuntosDgt.simulate(PointOpening(date(S.va_start), credit), date(S.va_asof))
    return Report(
        buildList {
            add(Line(S.va_points, plan.points.toString()))
            plan.nextAutomatic?.let { add(onDay(S.va_next, it.on)) }
        },
    )
}

private fun Answers.notification(): Report {
    val clock = if (selected(S.va_clock, S.region_madrid)) DehuClock.MADRID else DehuClock.CANARY
    val route = when (int(S.va_electronic)) {
        S.va_required_notice -> DehuRoute.MANDATORY
        S.va_chosen -> DehuRoute.EXPRESSLY_CHOSEN
        else -> null
    }
    val at = OffsetDateTime.parse(value(S.va_available))
    require(clock.zone.rules.isValidOffset(at.toLocalDateTime(), at.offset))
    val result = DehuTimeline.evaluate(DehuNotice(requireNotNull(route), at.toInstant(), clock), now)
    val day = when (result) {
        is DehuState.Available -> result.window.lastDay
        is DehuState.PresumedRejection -> result.window.lastDay
        else -> null
    }
    return Report(listOf(onDay(S.va_open_by, requireNotNull(day))), S.va_not_reply)
}

// Hand-entered dates can power reminders but must never become verified registry observations.
private fun Answers.power(): Report {
    val checked = date(S.va_checked)
    require(checked <= today)
    val expiry = PowerExpiry(checked, date(S.va_expiry), today)
    val label = if (expiry.daysLeft >= 0) S.va_left else S.va_elapsed
    return Report(listOf(Line(label, kotlin.math.abs(expiry.daysLeft).toString())), S.va_not_authority)
}

private fun Answers.checkId(): Report {
    val kind = identifiers.getValue(int(S.va_kind_id))
    return when (kind.check(value(S.va_code))) {
        is SpainIdCheck.ChecksumMatch -> outcome(S.va_checksum)
        is SpainIdCheck.NrcFormatOnly -> outcome(S.va_shape, S.va_nrc_scope)
        is SpainIdCheck.Rejected -> outcome(S.va_invalid_code, S.va_nrc_scope.takeIf { kind == SpainIdKind.AEAT_NRC })
    }
}
