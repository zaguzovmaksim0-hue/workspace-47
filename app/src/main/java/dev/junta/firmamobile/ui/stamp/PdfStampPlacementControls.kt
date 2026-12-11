package dev.junta.firmamobile.ui.stamp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.ui.theme.FirmaMono
import kotlin.math.roundToInt

private const val CONTROLS_COMPACT_SPACING_DP = 4
private const val CONTROLS_CHIP_SPACING_DP = 8

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampPresetChips(
    selectedPreset: PdfStampPreset,
    enabled: Boolean,
    labels: PdfStampSheetLabels,
    onSelect: (PdfStampPreset) -> Unit,
) {
    val entries = listOf(
        PdfStampPreset.BOTTOM_RIGHT to labels.bottomRightPreset,
        PdfStampPreset.BOTTOM_LEFT to labels.bottomLeftPreset,
        PdfStampPreset.TOP_RIGHT to labels.topRightPreset,
        PdfStampPreset.CUSTOM to labels.customPreset,
    )
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pdf-stamp-presets"),
        horizontalArrangement = Arrangement.spacedBy(CONTROLS_CHIP_SPACING_DP.dp),
        verticalArrangement = Arrangement.spacedBy(CONTROLS_COMPACT_SPACING_DP.dp),
    ) {
        entries.forEach { (preset, label) ->
            FilterChip(
                selected = selectedPreset == preset,
                onClick = { onSelect(preset) },
                enabled = enabled,
                label = { Text(label) },
                modifier = Modifier.testTag("pdf-stamp-preset-${preset.name.lowercase()}"),
            )
        }
    }
}

@Composable
internal fun StampCoordinateReadout(
    state: PdfStampPlacementState,
    labels: PdfStampSheetLabels,
) {
    val error = state.validationError
    val pdf = state.toPdfRect()
    if (error != null || pdf == null) {
        Text(
            text = validationErrorMessage(error ?: PlacementValidationError.PAGE_TOO_SMALL, labels),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("pdf-stamp-validation-error"),
        )
    } else {
        Text(
            text = "p. ${state.oneBasedPageNumber} · " +
                "(${pdf.llx.roundToInt()}, ${pdf.lly.roundToInt()}) – " +
                "(${pdf.urx.roundToInt()}, ${pdf.ury.roundToInt()}) pt",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FirmaMono,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("pdf-stamp-coordinates"),
        )
    }
}

@Composable
internal fun StampSheetActionsRow(
    state: PdfStampPlacementState,
    confirmEnabled: Boolean,
    labels: PdfStampSheetLabels,
    callbacks: PdfStampSheetCallbacks,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CONTROLS_CHIP_SPACING_DP.dp, Alignment.End),
    ) {
        OutlinedButton(
            onClick = callbacks.onCancel,
            modifier = Modifier.testTag("pdf-stamp-cancel"),
        ) {
            Text(labels.cancelAction)
        }
        Button(
            onClick = {
                val pdfRect = state.toPdfRect()
                if (confirmEnabled && pdfRect != null) {
                    callbacks.onConfirm(state, pdfRect)
                }
            },
            enabled = confirmEnabled,
            modifier = Modifier.testTag("pdf-stamp-confirm"),
        ) {
            Text(labels.confirmAction)
        }
    }
}

private fun validationErrorMessage(
    error: PlacementValidationError,
    labels: PdfStampSheetLabels,
): String = when (error) {
    PlacementValidationError.PAGE_OUT_OF_RANGE -> labels.pageOutOfRangeError
    PlacementValidationError.PAGE_TOO_SMALL -> labels.pageTooSmallError
    PlacementValidationError.INVALID_PAGE_GEOMETRY -> labels.invalidGeometryError
}
