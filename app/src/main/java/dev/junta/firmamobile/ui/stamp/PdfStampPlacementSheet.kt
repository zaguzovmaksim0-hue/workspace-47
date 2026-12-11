package dev.junta.firmamobile.ui.stamp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.junta.firmamobile.ui.theme.FirmaMono
import kotlin.math.roundToInt

private const val MAX_SHEET_WIDTH_DP = 560
private const val SHEET_PADDING_DP = 16
private const val OUTER_MARGIN_DP = 12
private const val SECTION_SPACING_DP = 12
private const val COMPACT_SPACING_DP = 4
private const val HANDLE_TOUCH_SIZE_DP = 28
private const val HANDLE_DOT_SIZE_DP = 12
private const val STAMP_CORNER_RADIUS_DP = 4
private const val STAMP_BORDER_WIDTH_DP = 1.5f
private const val PAGE_BORDER_WIDTH_DP = 1
private const val STAMP_FILL_ALPHA = 0.16f
private const val STAMP_TEXT_PADDING_DP = 6
private const val MIN_PREVIEW_ASPECT = 0.5f
private const val MAX_PREVIEW_ASPECT = 2.0f
private const val STAMP_TITLE_SP = 10
private const val STAMP_TITLE_LINE_SP = 12
private const val STAMP_ID_SP = 9
private const val STAMP_ID_LINE_SP = 11
private const val STAMP_DATE_SP = 8
private const val STAMP_DATE_LINE_SP = 10

/** Display labels for [PdfStampPlacementSheet], keeping the component self-contained. */
@Immutable
internal data class PdfStampSheetLabels(
    val title: String = "Posición del sello de firma",
    val subtitle: String = "Arrastra el recuadro o sus esquinas sobre la página.",
    val bottomRightPreset: String = "Inf. derecha",
    val bottomLeftPreset: String = "Inf. izquierda",
    val topRightPreset: String = "Sup. derecha",
    val customPreset: String = "Personalizada",
    val confirmAction: String = "Confirmar",
    val cancelAction: String = "Cancelar",
    val previousPageSymbol: String = "‹",
    val nextPageSymbol: String = "›",
    val pagePreviewDescription: String = "Vista previa de la página",
    val pageLoadingText: String = "Cargando vista previa…",
    val pageUnavailableText: String = "Vista previa no disponible",
    val pageTooSmallError: String = "La página es demasiado pequeña para el sello de firma.",
    val pageOutOfRangeError: String = "El documento supera el límite de 2000 páginas para sello visible.",
    val invalidGeometryError: String = "Geometría de página no compatible para sello visible.",
)

internal data class PdfStampSheetCallbacks(
    val onStateChange: (PdfStampPlacementState) -> Unit,
    val onConfirm: (PdfStampPlacementState, PdfStampRect) -> Unit,
    val onCancel: () -> Unit,
)

/**
 * Modal sheet / dialog for interactively positioning and resizing a visible PDF signature stamp
 * over an atomic [PdfPagePreviewSnapshot].
 */
@Composable
internal fun PdfStampPlacementSheet(
    state: PdfStampPlacementState,
    previewSnapshot: PdfPagePreviewSnapshot,
    callbacks: PdfStampSheetCallbacks,
    labels: PdfStampSheetLabels = PdfStampSheetLabels(),
) {
    val previewReady = isSnapshotAligned(state, previewSnapshot) &&
        !previewSnapshot.isLoading && previewSnapshot.bitmap != null
    val confirmEnabled = previewReady && state.validationError == null

    Dialog(
        onDismissRequest = callbacks.onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(OUTER_MARGIN_DP.dp)
                .widthIn(max = MAX_SHEET_WIDTH_DP.dp)
                .fillMaxWidth()
                .testTag("pdf-stamp-placement-sheet"),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(
                modifier = Modifier.padding(SHEET_PADDING_DP.dp),
                verticalArrangement = Arrangement.spacedBy(SECTION_SPACING_DP.dp),
            ) {
                StampSheetHeader(labels = labels, state = state, onStateChange = callbacks.onStateChange)
                Column(
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(SECTION_SPACING_DP.dp),
                ) {
                    InteractivePdfStampCanvas(
                        state = state,
                        previewSnapshot = previewSnapshot,
                        labels = labels,
                        onStateChange = callbacks.onStateChange,
                    )
                    StampPresetChips(
                        selectedPreset = state.preset,
                        enabled = state.validationError == null,
                        labels = labels,
                        onSelect = { preset -> callbacks.onStateChange(state.selectPreset(preset)) },
                    )
                    StampCoordinateReadout(state = state, labels = labels)
                }
                StampSheetActionsRow(
                    state = state,
                    confirmEnabled = confirmEnabled,
                    labels = labels,
                    callbacks = callbacks,
                )
            }
        }
    }
}

@Composable
private fun StampSheetHeader(
    labels: PdfStampSheetLabels,
    state: PdfStampPlacementState,
    onStateChange: (PdfStampPlacementState) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(COMPACT_SPACING_DP.dp)) {
        Text(
            text = labels.title,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() }
                .testTag("pdf-stamp-sheet-title"),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = labels.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.pageCount > 1) {
            StampPageSelector(labels = labels, state = state, onStateChange = onStateChange)
        }
    }
}

@Composable
private fun StampPageSelector(
    labels: PdfStampSheetLabels,
    state: PdfStampPlacementState,
    onStateChange: (PdfStampPlacementState) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { onStateChange(state.withPage(state.pageIndex - 1)) },
            enabled = state.canGoPrevPage,
            modifier = Modifier.testTag("pdf-stamp-prev-page"),
        ) {
            Text(labels.previousPageSymbol)
        }
        Text(
            text = "${state.oneBasedPageNumber} / ${state.pageCount}",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FirmaMono,
            modifier = Modifier.testTag("pdf-stamp-page-indicator"),
        )
        TextButton(
            onClick = { onStateChange(state.withPage(state.pageIndex + 1)) },
            enabled = state.canGoNextPage,
            modifier = Modifier.testTag("pdf-stamp-next-page"),
        ) {
            Text(labels.nextPageSymbol)
        }
    }
}

@Composable
internal fun InteractivePdfStampCanvas(
    state: PdfStampPlacementState,
    previewSnapshot: PdfPagePreviewSnapshot,
    labels: PdfStampSheetLabels,
    onStateChange: (PdfStampPlacementState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestState by rememberUpdatedState(state)
    val latestOnStateChange by rememberUpdatedState(onStateChange)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val latestCanvasSize by rememberUpdatedState(canvasSize)
    val pageAspect = state.pageGeometry.displaySizePt.aspectRatio.coerceIn(MIN_PREVIEW_ASPECT, MAX_PREVIEW_ASPECT)
    val shape = RoundedCornerShape(STAMP_CORNER_RADIUS_DP.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(pageAspect)
            .clip(shape)
            .background(Color.White)
            .border(PAGE_BORDER_WIDTH_DP.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .onSizeChanged { canvasSize = it }
            .testTag("pdf-stamp-canvas"),
    ) {
        PdfPageBackdrop(
            previewSnapshot = previewSnapshot,
            snapshotAligned = isSnapshotAligned(state, previewSnapshot),
            oneBasedPageNumber = state.oneBasedPageNumber,
            labels = labels,
        )
        val canRenderOverlay = canvasSize.width > 0 && canvasSize.height > 0 && state.validationError == null
        if (canRenderOverlay) {
            StampDraggableOverlay(
                state = state,
                canvasSize = canvasSize,
                onDragDelta = { dxPx, dyPx ->
                    val size = latestCanvasSize
                    if (size.width > 0 && size.height > 0) {
                        latestOnStateChange(
                            latestState.moveByNormalized(dxPx / size.width.toFloat(), dyPx / size.height.toFloat()),
                        )
                    }
                },
                onCornerResize = { corner, dxPx, dyPx ->
                    val size = latestCanvasSize
                    if (size.width > 0 && size.height > 0) {
                        latestOnStateChange(
                            latestState.resizeByCorner(
                                corner,
                                dxPx / size.width.toFloat(),
                                dyPx / size.height.toFloat(),
                            ),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun PdfPageBackdrop(
    previewSnapshot: PdfPagePreviewSnapshot,
    snapshotAligned: Boolean,
    oneBasedPageNumber: Int,
    labels: PdfStampSheetLabels,
) {
    val activeBitmap = if (snapshotAligned && !previewSnapshot.isLoading) previewSnapshot.bitmap else null
    if (activeBitmap != null) {
        Image(
            bitmap = activeBitmap.asImageBitmap(),
            contentDescription = "${labels.pagePreviewDescription} $oneBasedPageNumber",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .fillMaxSize()
                .testTag("pdf-stamp-page-image"),
        )
    } else {
        val statusText = if (previewSnapshot.isLoading || !snapshotAligned) {
            labels.pageLoadingText
        } else {
            labels.pageUnavailableText
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StampDraggableOverlay(
    state: PdfStampPlacementState,
    canvasSize: IntSize,
    onDragDelta: (Float, Float) -> Unit,
    onCornerResize: (StampResizeCorner, Float, Float) -> Unit,
) {
    val density = LocalDensity.current
    val screenSize = ScreenPageSize(canvasSize.width.toFloat(), canvasSize.height.toFloat())
    val rectPx = PdfStampCoordinateMapper.normalizedToScreen(state.normalizedBox, screenSize)
    val accent = MaterialTheme.colorScheme.primary
    val latestOnDrag by rememberUpdatedState(onDragDelta)

    Box(
        modifier = Modifier
            .offset { IntOffset(rectPx.xPx.roundToInt(), rectPx.yPx.roundToInt()) }
            .width(with(density) { rectPx.widthPx.toDp() })
            .height(with(density) { rectPx.heightPx.toDp() })
            .clip(RoundedCornerShape(STAMP_CORNER_RADIUS_DP.dp))
            .background(accent.copy(alpha = STAMP_FILL_ALPHA))
            .border(
                border = BorderStroke(STAMP_BORDER_WIDTH_DP.dp, accent),
                shape = RoundedCornerShape(STAMP_CORNER_RADIUS_DP.dp),
            )
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnDrag(dragAmount.x, dragAmount.y)
                }
            }
            .semantics { contentDescription = state.previewInfo.signerCommonName }
            .testTag("pdf-stamp-box"),
        contentAlignment = Alignment.CenterStart,
    ) {
        StampPreviewContent(previewInfo = state.previewInfo)
    }

    StampCornerHandles(
        rectPx = rectPx,
        handleHalfPx = with(density) { (HANDLE_TOUCH_SIZE_DP.dp / 2).roundToPx() },
        accent = accent,
        onCornerResize = onCornerResize,
    )
}

@Composable
private fun StampPreviewContent(previewInfo: PdfStampPreviewInfo) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(STAMP_TEXT_PADDING_DP.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = previewInfo.signerCommonName,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = STAMP_TITLE_SP.sp,
                lineHeight = STAMP_TITLE_LINE_SP.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (previewInfo.signerIdentifier.isNotBlank()) {
            Text(
                text = previewInfo.signerIdentifier,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FirmaMono,
                    fontSize = STAMP_ID_SP.sp,
                    lineHeight = STAMP_ID_LINE_SP.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = previewInfo.formattedDate,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FirmaMono,
                fontSize = STAMP_DATE_SP.sp,
                lineHeight = STAMP_DATE_LINE_SP.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StampCornerHandles(
    rectPx: ScreenStampRect,
    handleHalfPx: Int,
    accent: Color,
    onCornerResize: (StampResizeCorner, Float, Float) -> Unit,
) {
    val left = rectPx.xPx.roundToInt()
    val top = rectPx.yPx.roundToInt()
    val right = (rectPx.xPx + rectPx.widthPx).roundToInt()
    val bottom = (rectPx.yPx + rectPx.heightPx).roundToInt()
    val corners = listOf(
        StampResizeCorner.TOP_LEFT to IntOffset(left, top),
        StampResizeCorner.TOP_RIGHT to IntOffset(right, top),
        StampResizeCorner.BOTTOM_LEFT to IntOffset(left, bottom),
        StampResizeCorner.BOTTOM_RIGHT to IntOffset(right, bottom),
    )
    corners.forEach { (corner, center) ->
        StampResizeHandle(
            corner = corner,
            center = center,
            handleHalfPx = handleHalfPx,
            accent = accent,
            onResize = onCornerResize,
        )
    }
}

@Composable
private fun StampResizeHandle(
    corner: StampResizeCorner,
    center: IntOffset,
    handleHalfPx: Int,
    accent: Color,
    onResize: (StampResizeCorner, Float, Float) -> Unit,
) {
    val latestOnResize by rememberUpdatedState(onResize)
    Box(
        modifier = Modifier
            .offset { IntOffset(center.x - handleHalfPx, center.y - handleHalfPx) }
            .size(HANDLE_TOUCH_SIZE_DP.dp)
            .pointerInput(corner) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnResize(corner, dragAmount.x, dragAmount.y)
                }
            }
            .testTag("pdf-stamp-handle-${corner.name.lowercase()}"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(HANDLE_DOT_SIZE_DP.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(STAMP_BORDER_WIDTH_DP.dp, accent, CircleShape),
        )
    }
}

private fun isSnapshotAligned(
    state: PdfStampPlacementState,
    snapshot: PdfPagePreviewSnapshot,
): Boolean {
    val digestMatches = state.documentDigest.isEmpty() || snapshot.documentDigest == state.documentDigest
    return digestMatches && snapshot.pageIndex == state.pageIndex && snapshot.pageGeometry == state.pageGeometry
}
