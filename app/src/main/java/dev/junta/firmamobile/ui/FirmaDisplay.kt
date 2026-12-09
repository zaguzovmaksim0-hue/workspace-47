package dev.junta.firmamobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.ui.theme.Firma
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.roundToInt

internal val FirmaDisplayShape = RoundedCornerShape(16.dp)
private const val SEGMENTS = CertificateValidityPresentation.SEGMENT_COUNT
private val SegmentGap = 3.dp
private val SegmentHeight = 17.dp
private val InlineFactsWidth = 300.dp
private const val GAUGE_SWEEP_MILLIS = 760
private const val SCAN_MILLIS = 1_100
private const val SCAN_WIDTH = 5
private const val FUTURE_ALPHA = 0.94f
private const val WIDE_DIGITS = 4
private const val COMPACT_MIN_DAYS = 60

internal fun compactValidityEligible(status: CertificateValidityStatus, days: Long): Boolean =
    status == CertificateValidityStatus.VALID && days > COMPACT_MIN_DAYS

internal enum class ValidityDisplayMode { EXPANDED, COMPACT }

/**
 * Days of validity left, as a dark device display: the count, the expiry date and a strip of
 * [SEGMENTS] cells spanning the whole validity period, past cells dark and today in orange.
 * Screen readers get one sentence instead of the printed fragments.
 */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaValidityDisplay(
    summary: CertificateSummary,
    snapshot: CertificateClockSnapshot,
    modifier: Modifier = Modifier,
    mode: ValidityDisplayMode = ValidityDisplayMode.EXPANDED,
    onToggle: (() -> Unit)? = null,
    home: Boolean = false,
) {
    val zone = snapshot.zone
    val validity = snapshot.validity(summary)
    val days = validity.daysRemaining
    val presentation = rememberHomeLocalePresentation()
    val status = presentation.text(validity.status.labelRes())
    val expiry = homeExpiryDate(summary.validUntil, zone, presentation.locale)
    val spoken = validityDescription(summary, zone, status, days, presentation)
    val compact = mode == ValidityDisplayMode.COMPACT && compactValidityEligible(validity.status, days)
    if (compact && onToggle != null) {
        CompactValidityBar(status, expiry, days, presentation, modifier, onToggle)
        return
    }
    val toggleModifier = if (onToggle != null) {
        val expanded = presentation.text(R.string.wave23_saved_details_expanded)
        Modifier.clickable(onClick = onToggle).semantics(mergeDescendants = true) {
            contentDescription = spoken
            stateDescription = expanded
            liveRegion = LiveRegionMode.Polite
        }
    } else {
        Modifier.clearAndSetSemantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .firmaDisplay(FirmaDisplayShape)
            .testTag("certificate-validity-display")
            .then(toggleModifier)
            .padding(start = 20.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
    ) {
        val stacked = maxWidth < InlineFactsWidth * LocalDensity.current.fontScale ||
            days.toString().length > WIDE_DIGITS
        Column {
            Text(
                status, color = Firma.displayText, style = MaterialTheme.typography.bodyMedium,
                modifier = if (home && validity.status == CertificateValidityStatus.VALID) {
                    Modifier.testTag("certificate-validity-status")
                } else Modifier,
            )
            ValidityFigures(days, expiry, stacked, presentation)
            ValidityGauge(summary, zone, validity, showScaleLabels = !stacked, presentation = presentation)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun CompactValidityBar(
    status: String,
    expiry: String,
    days: Long,
    presentation: HomeLocalePresentation,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val quantity = days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val remaining = presentation.quantity(R.plurals.home_days_remaining, quantity, days)
    val until = presentation.text(R.string.display_until)
    val collapsed = presentation.text(R.string.wave23_saved_details_collapsed)
    Row(
        modifier = modifier.fillMaxWidth().firmaDisplay(FirmaDisplayShape)
            .heightIn(min = 48.dp).testTag("certificate-validity-display")
            .clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { stateDescription = collapsed }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(status, color = Firma.displayText, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("certificate-validity-status"))
            Text("$remaining · $until $expiry", color = Firma.displayMuted,
                style = MaterialTheme.typography.bodySmall)
        }
        Text("⌄", color = Firma.displayText, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.clearAndSetSemantics {})
    }
}

/** Only the gauge animates. Both the printed facts and their spoken description use the same snapshot. */
@Composable
private fun ValidityFigures(days: Long, expiry: String, stacked: Boolean, presentation: HomeLocalePresentation) {
    val ink = Firma.displayText
    val muted = Firma.displayMuted
    val quantity = days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    if (stacked) {
        Text(
            text = presentation.quantity(R.plurals.certificate_validity_days_left, quantity, days),
            color = ink,
            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
        )
        DisplayUntil(expiry, ink, muted, Alignment.Start, presentation)
    } else {
        Row(verticalAlignment = Alignment.Bottom) {
            val digits = if (days.toString().length >= WIDE_DIGITS) 50.sp else 62.sp
            DisplayNumber(days.toString(), digits, ink)
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = presentation.quantity(R.plurals.display_days_left, quantity),
                modifier = Modifier.weight(1f).padding(bottom = 8.dp),
                color = muted,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.sp,
                lineHeight = 16.sp,
            )
            DisplayUntil(expiry, ink, muted, Alignment.End, presentation)
        }
    }
}

@Composable
private fun validityDescription(
    summary: CertificateSummary,
    zone: ZoneId,
    status: String,
    days: Long,
    presentation: HomeLocalePresentation,
): String {
    val quantity = days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val spokenDays = presentation.quantity(R.plurals.certificate_validity_days_left, quantity, days)
    val formatter = DateTimeFormatter.ofPattern("d MMM uuuu HH:mm:ss XXX", presentation.locale).withZone(zone)
    val spokenDates = presentation.text(
        R.string.certificate_validity,
        formatter.format(summary.validFrom),
        formatter.format(summary.validUntil),
    )
    return "$status. $spokenDays. $spokenDates"
}

@Composable
private fun ValidityGauge(
    summary: CertificateSummary,
    zone: ZoneId,
    validity: CertificateValidityPresentation,
    showScaleLabels: Boolean,
    presentation: HomeLocalePresentation,
) {
    val sweep = remember(summary) { Animatable(0f) }
    LaunchedEffect(summary) {
        sweep.animateTo(1f, tween(durationMillis = GAUGE_SWEEP_MILLIS, easing = FastOutSlowInEasing))
    }
    val locale = presentation.locale
    val expired = validity.status == CertificateValidityStatus.EXPIRED
    val off = Firma.displayOff
    val accent = if (expired) off else Firma.displayAccent
    val lit = Firma.displayText
    Spacer(modifier = Modifier.height(6.dp))
    Canvas(modifier = Modifier.fillMaxWidth().height(SegmentHeight)) {
        drawSegments(validity.segmentIndex, sweep.value, off, accent, lit)
    }
    if (showScaleLabels) {
        Spacer(modifier = Modifier.height(6.dp))
        DisplayScale(
            start = homeMonthLabel(summary.validFrom, zone, locale),
            today = presentation.text(R.string.display_today),
            end = homeMonthLabel(summary.validUntil, zone, locale),
            todayIndex = validity.segmentIndex.takeUnless { expired },
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DisplayNumber(value: String, size: TextUnit, color: Color) {
    Text(
        text = value,
        color = color,
        style = MaterialTheme.typography.displayLarge.copy(
            fontSize = size,
            lineHeight = size,
            fontFeatureSettings = "tnum",
        ),
        maxLines = 1,
    )
}

/** Keep the full expiry date readable in either arrangement. */
@Suppress("FunctionNaming")
@Composable
private fun DisplayUntil(
    date: String, ink: Color, muted: Color, alignment: Alignment.Horizontal, presentation: HomeLocalePresentation,
) {
    Column(horizontalAlignment = alignment, modifier = Modifier.padding(bottom = 4.dp)) {
        Text(presentation.text(R.string.display_until), color = muted, style = firmaMono(12.sp))
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = date, color = ink, style = firmaMono(15.sp), fontWeight = FontWeight.Medium)
    }
}

/** Start and end months under the strip, with "today" under today's cell when it fits between them. */
@Suppress("FunctionNaming")
@Composable
private fun DisplayScale(start: String, today: String, end: String, todayIndex: Int?) {
    val muted = Firma.displayMuted
    val accent = Firma.displayAccent
    Layout(
        content = {
            Text(start, color = muted, style = firmaMono(12.sp), maxLines = 1)
            Text(today, color = accent, style = MaterialTheme.typography.bodySmall, fontSize = 12.5.sp, maxLines = 1)
            Text(end, color = muted, style = firmaMono(12.sp), maxLines = 1)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0)
        val first = measurables[0].measure(loose)
        val middle = measurables[1].measure(loose)
        val last = measurables[2].measure(loose)
        val width = constraints.maxWidth
        val height = maxOf(first.height, middle.height, last.height)
        layout(width, height) {
            first.placeRelative(0, 0)
            last.placeRelative(width - last.width, 0)
            if (todayIndex != null) {
                val gap = SegmentGap.toPx()
                val cell = (width - gap * (SEGMENTS - 1)) / SEGMENTS
                val centre = todayIndex * (cell + gap) + cell / 2
                val min = first.width + 6.dp.roundToPx()
                val max = width - last.width - 6.dp.roundToPx() - middle.width
                if (min <= max) {
                    middle.placeRelative((centre - middle.width / 2f).roundToInt().coerceIn(min, max), 0)
                }
            }
        }
    }
}

private fun DrawScope.drawSegments(todayIndex: Int?, boot: Float, off: Color, accent: Color, lit: Color) {
    val gap = SegmentGap.toPx()
    val cell = (size.width - gap * (SEGMENTS - 1)) / SEGMENTS
    val radius = CornerRadius(2.5.dp.toPx())
    val shown = boot * SEGMENTS
    for (index in 0 until SEGMENTS) {
        val color = when {
            index >= shown -> off
            todayIndex == null || index > todayIndex -> lit.copy(alpha = FUTURE_ALPHA)
            index == todayIndex -> accent
            else -> off
        }
        drawRoundRect(
            color = color,
            topLeft = Offset(index * (cell + gap), 0f),
            size = Size(cell, size.height),
            cornerRadius = radius,
        )
    }
}

/** Busy display while the certificate is being checked: a lit window scanning along the strip. */
@Suppress("FunctionNaming")
@Composable
internal fun FirmaBusyDisplay(text: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "display-scan")
    val scan by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SCAN_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "display-scan-position",
    )
    val off = Firma.displayOff
    val lit = Firma.displayText
    Column(
        modifier = modifier
            .fillMaxWidth()
            .firmaDisplay(FirmaDisplayShape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FirmaLed(FirmaLedState.BUSY)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = text,
                color = Firma.displayText,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(SegmentHeight)) {
            val gap = SegmentGap.toPx()
            val cell = (size.width - gap * (SEGMENTS - 1)) / SEGMENTS
            val head = scan * (SEGMENTS - SCAN_WIDTH)
            for (index in 0 until SEGMENTS) {
                val inside = index >= floor(head) && index < floor(head) + SCAN_WIDTH
                drawRoundRect(
                    color = if (inside) lit.copy(alpha = FUTURE_ALPHA) else off,
                    topLeft = Offset(index * (cell + gap), 0f),
                    size = Size(cell, size.height),
                    cornerRadius = CornerRadius(2.5.dp.toPx()),
                )
            }
        }
    }
}
