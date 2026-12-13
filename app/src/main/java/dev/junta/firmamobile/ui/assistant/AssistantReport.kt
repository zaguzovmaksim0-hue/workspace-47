package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

private const val CENTS = 2

internal class Line(val label: Int, val content: String = "", val localized: Int? = null, val amount: Boolean = false)

internal class Report(val lines: List<Line>, val note: Int? = null, val calendar: String? = null)

internal fun euros(label: Int, value: BigDecimal): Line =
    Line(label, value.setScale(CENTS, RoundingMode.HALF_UP).toPlainString(), amount = true)

internal fun displayDate(day: LocalDate): String = day.format(localFormat)
internal fun onDay(label: Int, value: LocalDate) = Line(label, value.format(localFormat))
internal fun review() = Report(listOf(Line(S.va_review)))
internal fun outcome(label: Int, note: Int? = null) = Report(listOf(Line(label)), note)
