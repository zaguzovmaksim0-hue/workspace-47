package dev.junta.firmamobile.ui.stamp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R

/** Display labels for [PdfStampPlacementSheet], keeping the component self-contained. */
@Immutable
internal data class PdfStampSheetLabels(
    val title: String,
    val subtitle: String,
    val bottomRightPreset: String,
    val bottomLeftPreset: String,
    val topRightPreset: String,
    val customPreset: String,
    val confirmAction: String,
    val cancelAction: String,
    val previousPageSymbol: String,
    val nextPageSymbol: String,
    val pagePreviewDescription: String,
    val pageLoadingText: String,
    val pageUnavailableText: String,
    val pageTooSmallError: String,
    val pageOutOfRangeError: String,
    val invalidGeometryError: String,
)

@Composable
internal fun stampLabels() = PdfStampSheetLabels(
    title = stringResource(R.string.dv_stamp),
    subtitle = stringResource(R.string.dv_drag),
    bottomRightPreset = stringResource(R.string.dv_bottom_right),
    bottomLeftPreset = stringResource(R.string.dv_bottom_left),
    topRightPreset = stringResource(R.string.dv_top_right),
    customPreset = stringResource(R.string.dv_custom),
    confirmAction = stringResource(R.string.dv_apply),
    cancelAction = stringResource(R.string.dv_cancel),
    previousPageSymbol = stringResource(R.string.dv_previous),
    nextPageSymbol = stringResource(R.string.dv_next),
    pagePreviewDescription = stringResource(R.string.dv_preview),
    pageLoadingText = stringResource(R.string.dv_loading),
    pageUnavailableText = stringResource(R.string.dv_unavailable),
    pageTooSmallError = stringResource(R.string.dv_small),
    pageOutOfRangeError = stringResource(R.string.dv_range),
    invalidGeometryError = stringResource(R.string.dv_geometry),
)
