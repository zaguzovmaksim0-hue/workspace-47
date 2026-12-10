package dev.junta.firmamobile.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import kotlin.math.roundToInt

private const val RETENTION_DISABLED_ALPHA = 0.5f
private const val RETENTION_STACK_FONT_SCALE = 1.3f
private const val THUMB_DAMPING = 0.78f
private val MinRetentionTarget = 48.dp
private val MinRetentionTrackWidth = 288.dp
private val TrackShape = RoundedCornerShape(15.dp)
private val ThumbShape = RoundedCornerShape(11.dp)

private fun StoredCertificateReference.retentionOwnerKey(): String {
    val uriText = uri.toString()
    return "certificate-retention:${uriText.length}:$uriText:${selectedCertificateSha256.orEmpty()}"
}

private val retentionOwnerSaver = Saver<Pair<String?, CertificateUnlockRetention>, List<String?>>(
    save = { (ownerKey, choice) -> listOf(ownerKey, choice.name) },
    restore = { saved ->
        val ownerKey = saved.getOrNull(0)
        val choice = CertificateUnlockRetention.entries.firstOrNull { it.name == saved.getOrNull(1) }
            ?: CertificateUnlockRetention.FIFTEEN_MINUTES
        ownerKey to choice
    },
)

/**
 * Persists the hoisted per-certificate retention selection across configuration changes,
 * transient [CertificateUiState.LoadingReference] frames, and process recreation while resetting
 * to [CertificateUnlockRetention.FIFTEEN_MINUTES] when cleared or switched to another certificate.
 */
@Composable
internal fun rememberCertificateUnlockRetention(
    reference: StoredCertificateReference?,
    clearOwner: Boolean = false,
): MutableState<CertificateUnlockRetention> {
    val incomingKey = reference?.retentionOwnerKey()
    val savedState = rememberSaveable(stateSaver = retentionOwnerSaver) {
        mutableStateOf(incomingKey to CertificateUnlockRetention.FIFTEEN_MINUTES)
    }
    SideEffect {
        val (ownerKey, choice) = savedState.value
        if (clearOwner) {
            if (ownerKey != null || choice != CertificateUnlockRetention.FIFTEEN_MINUTES) {
                savedState.value = null to CertificateUnlockRetention.FIFTEEN_MINUTES
            }
        } else if (incomingKey != null && ownerKey != incomingKey) {
            savedState.value = incomingKey to CertificateUnlockRetention.FIFTEEN_MINUTES
        }
    }
    return remember(incomingKey, clearOwner, savedState) {
        object : MutableState<CertificateUnlockRetention> {
            override var value: CertificateUnlockRetention
                get() {
                    val (ownerKey, choice) = savedState.value
                    return if (!clearOwner && incomingKey != null && ownerKey == incomingKey) {
                        choice
                    } else {
                        CertificateUnlockRetention.FIFTEEN_MINUTES
                    }
                }
                set(next) {
                    if (!clearOwner && incomingKey != null) {
                        savedState.value = incomingKey to next
                    }
                }

            override fun component1(): CertificateUnlockRetention = value
            override fun component2(): (CertificateUnlockRetention) -> Unit = { value = it }
        }
    }
}

/**
 * Unlock period as a three-position slide switch moulded into the body. Each position is a
 * radio button. The caller owns the per-certificate choice; reflow or recreation must never
 * submit a remembered duration to a different certificate.
 */
// Compose UI entry points use PascalCase by convention.
@Suppress("FunctionNaming")
@Composable
internal fun CertificateUnlockRetentionSelector(
    selected: CertificateUnlockRetention,
    enabled: Boolean,
    onSelected: (CertificateUnlockRetention) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val pick: (CertificateUnlockRetention) -> Unit = { option ->
        if (enabled && option != selected) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onSelected(option)
        }
    }
    Column(modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else RETENTION_DISABLED_ALPHA)) {
        Text(
            text = stringResource(R.string.certificate_retention_label, stringResource(selected.labelResource())),
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            color = JuntaInk,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = stringResource(R.string.wave12_cert_life_retention),
            modifier = Modifier.fillMaxWidth(),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(modifier = Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val availableWidth = maxWidth
            if (useRetentionRadioList(availableWidth, LocalDensity.current.fontScale)) {
                RetentionRadioList(selected, enabled, pick)
            } else {
                RetentionTrack(selected, enabled, pick)
            }
        }
    }
}

/** Allow for the scaled width of each label before offering the three-across track. */
internal fun useRetentionRadioList(width: Dp, fontScale: Float): Boolean =
    fontScale >= RETENTION_STACK_FONT_SCALE || width < MinRetentionTrackWidth * fontScale.coerceAtLeast(1f)

@Composable
private fun RetentionTrack(
    selected: CertificateUnlockRetention,
    enabled: Boolean,
    onSelected: (CertificateUnlockRetention) -> Unit,
) {
    val choices = CertificateUnlockRetention.entries
    val position by animateFloatAsState(
        targetValue = choices.indexOf(selected).toFloat(),
        animationSpec = spring(dampingRatio = THUMB_DAMPING, stiffness = Spring.StiffnessMediumLow),
        label = "retention-thumb",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .firmaBodyRecess(TrackShape, depth = 3.dp)
            .padding(4.dp)
            .selectableGroup()
            .testTag("certificate-retention-menu"),
    ) {
        RetentionThumb(position = position, cells = choices.size, enabled = enabled)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            choices.forEach { option ->
                RetentionPosition(option, chosen = option == selected, enabled = enabled) { onSelected(option) }
            }
        }
    }
}

private fun CertificateUnlockRetention.labelResource(): Int = when (this) {
    CertificateUnlockRetention.FIFTEEN_MINUTES -> R.string.certificate_retention_fifteen_minutes
    CertificateUnlockRetention.ONE_HOUR -> R.string.certificate_retention_one_hour
    CertificateUnlockRetention.ONE_DAY -> R.string.certificate_retention_one_day
}

/** The light thumb, one cell wide, slid to [position] (in cells) along the track. */
@Suppress("FunctionNaming")
@Composable
private fun BoxScope.RetentionThumb(position: Float, cells: Int, enabled: Boolean) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .layout { measurable, constraints ->
                val cell = constraints.maxWidth / cells
                val thumb = measurable.measure(Constraints.fixed(cell, constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    thumb.placeRelative((position * cell).roundToInt(), 0)
                }
            },
    ) {
        FirmaKey(
            onClick = null,
            style = FirmaKeyStyle.LIGHT,
            shape = ThumbShape,
            modifier = Modifier.fillMaxSize(),
            depth = 2.dp,
            enabled = enabled,
            role = null,
        ) {}
    }
}

/** One switch position: a full-size radio target; the label padding is inside the target. */
@Suppress("FunctionNaming")
@Composable
private fun RowScope.RetentionPosition(
    option: CertificateUnlockRetention,
    chosen: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = MinRetentionTarget)
            .testTag("certificate-retention-${option.name}")
            .selectable(
                selected = chosen,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onPick,
            )
            .padding(bottom = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(option.labelResource()),
            modifier = Modifier.fillMaxWidth(),
            color = if (chosen) Firma.keyLightInk else JuntaInk,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal,
            textAlign = TextAlign.Center,
        )
    }
}

/** At larger text sizes the full-width choices can grow without clipping their labels. */
@Suppress("FunctionNaming")
@Composable
private fun RetentionRadioList(
    selected: CertificateUnlockRetention,
    enabled: Boolean,
    onSelected: (CertificateUnlockRetention) -> Unit,
) {
    Column(Modifier.fillMaxWidth().selectableGroup().testTag("certificate-retention-menu")) {
        CertificateUnlockRetention.entries.forEach { option ->
            val chosen = option == selected
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = MinRetentionTarget)
                    .testTag("certificate-retention-${option.name}")
                    .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton) { onSelected(option) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = chosen, onClick = null, enabled = enabled)
                Text(
                    text = stringResource(option.labelResource()),
                    modifier = Modifier.weight(1f).padding(start = 12.dp).fillMaxWidth(),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
