package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.habiles.AgeArea
import dev.junta.firmamobile.habiles.AgePlace
import dev.junta.firmamobile.habiles.Deadline
import dev.junta.firmamobile.habiles.DeadlineCalendar
import dev.junta.firmamobile.habiles.DeadlineUnit
import dev.junta.firmamobile.habiles.calculateDeadline
import dev.junta.firmamobile.recursos.ActStage
import dev.junta.firmamobile.recursos.Appeal
import dev.junta.firmamobile.recursos.AppealCalendarExport
import dev.junta.firmamobile.recursos.AppealDeadlines
import dev.junta.firmamobile.recursos.AppealResult
import dev.junta.firmamobile.recursos.AppealRoute
import dev.junta.firmamobile.recursos.AppealTrigger
import dev.junta.firmamobile.recursos.FilingCalendar
import dev.junta.firmamobile.recursos.Procedure
import dev.junta.firmamobile.silencio.NoticeCheck
import dev.junta.firmamobile.silencio.ResolutionTerm
import dev.junta.firmamobile.silencio.SilenceCalendar
import dev.junta.firmamobile.silencio.SilenceEstimate
import dev.junta.firmamobile.silencio.SilenceFile
import dev.junta.firmamobile.silencio.SilenceRule
import dev.junta.firmamobile.silencio.StartEvidence
import dev.junta.firmamobile.silencio.VerifiedTimeline
import dev.junta.firmamobile.silencio.assessSilence
import java.time.LocalDate
import java.util.UUID

private val first = LocalDate.parse("2026-01-01")
private val last = LocalDate.parse("2027-12-31")
private val areas = mapOf(
    S.region_andalusia to AgeArea.ANDALUSIA, S.region_aragon to AgeArea.ARAGON,
    S.region_asturias to AgeArea.ASTURIAS, S.region_balearic_islands to AgeArea.BALEARIC_ISLANDS,
    S.va_hierro to AgeArea.EL_HIERRO, S.va_fuert to AgeArea.FUERTEVENTURA, S.va_gc to AgeArea.GRAN_CANARIA,
    S.va_gomera to AgeArea.LA_GOMERA, S.va_palma to AgeArea.LA_PALMA, S.va_lanzarote to AgeArea.LANZAROTE,
    S.va_graciosa to AgeArea.LA_GRACIOSA, S.va_tenerife to AgeArea.TENERIFE, S.region_cantabria to AgeArea.CANTABRIA,
    S.region_castile_and_leon to AgeArea.CASTILE_AND_LEON, S.region_castile_la_mancha to AgeArea.CASTILE_LA_MANCHA,
    S.va_catalonia to AgeArea.CATALONIA_EXCEPT_ARAN, S.va_aran to AgeArea.ARAN,
    S.region_extremadura to AgeArea.EXTREMADURA, S.region_galicia to AgeArea.GALICIA,
    S.region_madrid to AgeArea.MADRID, S.region_murcia to AgeArea.MURCIA, S.region_navarre to AgeArea.NAVARRE,
    S.region_basque_country to AgeArea.BASQUE_COUNTRY, S.region_la_rioja to AgeArea.LA_RIOJA,
    S.region_valencian_community to AgeArea.VALENCIAN_COMMUNITY, S.region_ceuta to AgeArea.CEUTA,
    S.region_melilla to AgeArea.MELILLA,
)

internal fun placeFields() = listOf(
    InputField(S.va_residence_area, Entry.CHOICE, areas.keys.toList()),
    InputField(S.va_office, Entry.CHOICE, areas.keys.toList()),
    InputField(S.va_holidays, Entry.HOLIDAYS),
    choice(S.va_confirm_local, S.va_yes, S.va_no),
)

/** Ordinary, in-person AGE cases only. Both calendars apply; no registry or court inference. */
internal fun Answers.places(): DeadlineCalendar.Ordinary {
    require(selected(S.va_confirm_local, S.va_yes))
    val holidays = value(S.va_holidays)
    val local = if (holidays == "0") emptySet() else holidays.split(',').map { requireNotNull(parseDay(it.trim())) }
    require(local.all { it in first..last })
    val years = (first.year..last.year).associateWith { year -> local.filter { it.year == year }.toSet() }
    return DeadlineCalendar.Ordinary(
        AgePlace(areas.getValue(int(S.va_residence_area)), years),
        AgePlace(areas.getValue(int(S.va_office)), years),
    )
}

private fun Answers.closedDates(): Set<LocalDate> {
    val calendar = places()
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
        .filter { calendar.isClosed(it) }.toSet()
}

internal fun Answers.deadline(): Report {
    val unit = when (int(S.va_unit)) {
        S.va_working -> DeadlineUnit.WORKING_DAYS
        S.va_natural -> DeadlineUnit.CALENDAR_DAYS
        S.va_months -> DeadlineUnit.MONTHS
        else -> DeadlineUnit.YEARS
    }
    val result = calculateDeadline(date(S.va_event), int(S.va_length), places(), unit)
    if (result !is Deadline.Calculated) return review()
    return Report(listOf(onDay(S.va_limit, result.dates.lastDay), onDay(S.va_start, result.dates.startsOn)))
}

internal fun Answers.appeal(): Report {
    val day = date(S.va_notice)
    require(day in first..last && !selected(S.va_stage, S.va_unsure))
    val open = selected(S.va_stage, S.va_alzada)
    val route = if (open) AppealRoute.ALZADA else AppealRoute.REPOSICION
    val stage = if (open) ActStage.OPEN_ADMINISTRATIVE_ROUTE else ActStage.ENDS_ADMINISTRATIVE_ROUTE
    val appeal = Appeal(route, stage, AppealTrigger.EXPRESS_NOTICE, day, Procedure.STANDARD_CONFIRMED)
    val calendar = FilingCalendar.administrative(first..last, closedDates(), emptySet())
    val result = AppealDeadlines.calculate(appeal, calendar)
    if (result !is AppealResult.Estimate) return review()
    return Report(
        listOf(onDay(S.va_limit, result.due)),
        calendar = AppealCalendarExport.render(result, now, UUID.randomUUID(), reminders = false),
    )
}

internal fun Answers.silence(): Report {
    val start = date(S.va_registered)
    if (!selected(S.va_no_changes, S.va_yes) || start !in first..last) return review()
    val rule = if (selected(S.va_action, S.va_alzada)) SilenceRule.ALZADA_ORDINARY else SilenceRule.REPOSICION
    val case = SilenceFile(
        rule, StartEvidence.RegistryEntry(start), ResolutionTerm.NamedProcedure, VerifiedTimeline(),
        NoticeCheck.NoneAfterReview,
    )
    val calendar = SilenceCalendar(first, last, closedDates())
    return when (val result = assessSilence(case, today, calendar)) {
        is SilenceEstimate.Pending -> Report(listOf(onDay(S.va_reply_due, result.due)), S.va_pending)
        is SilenceEstimate.Possible -> Report(listOf(onDay(S.va_reply_due, result.due)), S.va_check_silence)
        else -> review()
    }
}
