package dev.junta.firmamobile.ui.polish

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.FirmaMono
import java.util.Locale
import kotlinx.coroutines.launch

/** Metadata displayed on the cryptographic stamp confirmation card. */
@Immutable
data class CryptoStampMetadata(
    val documentName: String,
    val timestampLabel: String,
    val sha256Hex: String,
)

/** Stable test tags for [CryptoStampSuccessOverlay]. */
object CryptoStampOverlayTestTags {
    const val CARD = "crypto-stamp-success-card"
    const val SEAL = "crypto-stamp-seal"
    const val DOCUMENT_NAME = "crypto-stamp-document-name"
    const val TIMESTAMP = "crypto-stamp-timestamp"
    const val SHA256_PREFIX = "crypto-stamp-sha256-prefix"
    const val DISMISS_BUTTON = "crypto-stamp-dismiss-button"
}

private const val DEFAULT_SHA256_PREFIX_LENGTH = 12
private const val INITIAL_STAMP_SCALE = 1.32f
private const val INK_RING_DURATION_MS = 420
private const val INK_RING_MAX_ALPHA = 0.45f
private const val INK_RING_BASE_RATIO = 0.30f
private const val INK_RING_MAX_RATIO = 0.49f
private const val SEAL_CONTAINER_ALPHA = 0.14f
private const val INNER_RING_ALPHA = 0.65f
private const val INNER_RING_RATIO = 0.76f
private const val OUTER_DASH_ON_PX = 8f
private const val OUTER_DASH_OFF_PX = 5f
private const val CHECK_START_X = 0.30f
private const val CHECK_START_Y = 0.52f
private const val CHECK_MID_X = 0.44f
private const val CHECK_MID_Y = 0.66f
private const val CHECK_END_X = 0.71f
private const val CHECK_END_Y = 0.37f
private const val CHECKMARK_STROKE_DP = 3.2f
private const val SEAL_RING_STROKE_DP = 2.2f
private const val INNER_RING_STROKE_DP = 1.2f
private const val INK_RING_STROKE_DP = 2.5f

/**
 * Formats a SHA-256 hex digest into a compact uppercase prefix suitable for stamp display.
 * Strips optional `sha256:` prefix and whitespace; returns `"-"` when blank.
 */
fun formatShortSha256Prefix(
    sha256Hex: String,
    prefixLength: Int = DEFAULT_SHA256_PREFIX_LENGTH,
): String {
    require(prefixLength > 0) { "prefixLength must be positive" }
    val normalized = sha256Hex
        .trim()
        .removePrefix("sha256:")
        .removePrefix("SHA256:")
        .replace(" ", "")
        .uppercase(Locale.ROOT)
    if (normalized.isEmpty()) return "-"
    return normalized.take(prefixLength)
}

/** Reads the Android global animator scale; returns `true` when animations are disabled. */
fun isSystemReduceMotionEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) <= 0f
}.getOrDefault(false)

/**
 * Spring-animated cryptographic stamp confirmation card showing the signed document name,
 * timestamp, and short SHA-256 prefix.
 *
 * Matches the Material 3 [MaterialTheme.colorScheme] and [Firma] device palette and respects
 * [reduceMotion] / system accessibility animation preferences.
 */
@Suppress("LongParameterList")
@Composable
fun CryptoStampSuccessOverlay(
    metadata: CryptoStampMetadata,
    modifier: Modifier = Modifier,
    title: String = "Documento firmado",
    dismissLabel: String = "Aceptar",
    reduceMotion: Boolean? = null,
    playHaptics: Boolean = true,
    onDismiss: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val effectiveReduceMotion = reduceMotion ?: remember(context) { isSystemReduceMotionEnabled(context) }
    val stampScale = remember(effectiveReduceMotion) {
        Animatable(if (effectiveReduceMotion) 1f else INITIAL_STAMP_SCALE)
    }
    val inkRingProgress = remember(effectiveReduceMotion) {
        Animatable(if (effectiveReduceMotion) 1f else 0f)
    }

    LaunchedEffect(metadata, effectiveReduceMotion, playHaptics) {
        if (playHaptics) {
            CryptoStampHaptics.performStamp(context = context, view = view)
        }
        runStampRevealAnimation(
            reduceMotion = effectiveReduceMotion,
            stampScale = stampScale,
            inkRingProgress = inkRingProgress,
        )
    }

    val shortHash = remember(metadata.sha256Hex) { formatShortSha256Prefix(metadata.sha256Hex) }
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(CryptoStampOverlayTestTags.CARD)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription =
                    "$title: ${metadata.documentName}, ${metadata.timestampLabel}, SHA-256 $shortHash"
            },
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surface,
        contentColor = colorScheme.onSurface,
        border = BorderStroke(1.dp, colorScheme.outlineVariant),
        tonalElevation = 2.dp,
        shadowElevation = 4.dp,
    ) {
        CryptoStampCardBody(
            title = title,
            metadata = metadata,
            shortHash = shortHash,
            sealColor = Firma.led,
            stampScale = stampScale.value,
            inkRingProgress = inkRingProgress.value,
            reduceMotion = effectiveReduceMotion,
            dismissLabel = dismissLabel,
            onDismiss = onDismiss,
        )
    }
}

private suspend fun runStampRevealAnimation(
    reduceMotion: Boolean,
    stampScale: Animatable<Float, *>,
    inkRingProgress: Animatable<Float, *>,
) {
    if (reduceMotion) {
        stampScale.snapTo(1f)
        inkRingProgress.snapTo(1f)
        return
    }
    stampScale.snapTo(INITIAL_STAMP_SCALE)
    inkRingProgress.snapTo(0f)
    kotlinx.coroutines.coroutineScope {
        launch {
            stampScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
        launch {
            inkRingProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = INK_RING_DURATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CryptoStampCardBody(
    title: String,
    metadata: CryptoStampMetadata,
    shortHash: String,
    sealColor: Color,
    stampScale: Float,
    inkRingProgress: Float,
    reduceMotion: Boolean,
    dismissLabel: String,
    onDismiss: (() -> Unit)?,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CryptoStampSealEmblem(
            sealColor = sealColor,
            scale = stampScale,
            inkRingProgress = inkRingProgress,
            showExpandingRing = !reduceMotion,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(12.dp))
        StampMetadataPanel(metadata = metadata, shortHash = shortHash)
        if (onDismiss != null) {
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 48.dp)
                    .testTag(CryptoStampOverlayTestTags.DISMISS_BUTTON),
                colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.primary),
            ) {
                Text(
                    text = dismissLabel,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun StampMetadataPanel(
    metadata: CryptoStampMetadata,
    shortHash: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StampMetadataRow(
            label = "Documento",
            value = metadata.documentName,
            valueTag = CryptoStampOverlayTestTags.DOCUMENT_NAME,
            emphasize = true,
        )
        StampMetadataRow(
            label = "Fecha",
            value = metadata.timestampLabel,
            valueTag = CryptoStampOverlayTestTags.TIMESTAMP,
        )
        StampMetadataRow(
            label = "SHA-256",
            value = shortHash,
            valueTag = CryptoStampOverlayTestTags.SHA256_PREFIX,
        )
    }
}

@Composable
private fun CryptoStampSealEmblem(
    sealColor: Color,
    scale: Float,
    inkRingProgress: Float,
    showExpandingRing: Boolean,
) {
    Box(
        modifier = Modifier
            .size(84.dp)
            .testTag(CryptoStampOverlayTestTags.SEAL),
        contentAlignment = Alignment.Center,
    ) {
        if (showExpandingRing && inkRingProgress < 1f) {
            ExpandingInkRingCanvas(sealColor = sealColor, inkRingProgress = inkRingProgress)
        }
        SealBadgeCanvas(sealColor = sealColor, scale = scale)
    }
}

@Composable
private fun ExpandingInkRingCanvas(
    sealColor: Color,
    inkRingProgress: Float,
) {
    Canvas(modifier = Modifier.size(84.dp)) {
        val baseRadius = size.minDimension * INK_RING_BASE_RATIO
        val maxRadius = size.minDimension * INK_RING_MAX_RATIO
        val currentRadius = baseRadius + (maxRadius - baseRadius) * inkRingProgress
        val ringAlpha = ((1f - inkRingProgress) * INK_RING_MAX_ALPHA).coerceIn(0f, 1f)
        drawCircle(
            color = sealColor.copy(alpha = ringAlpha),
            radius = currentRadius,
            style = Stroke(width = INK_RING_STROKE_DP.dp.toPx()),
        )
    }
}

@Composable
private fun SealBadgeCanvas(
    sealColor: Color,
    scale: Float,
) {
    Canvas(
        modifier = Modifier
            .size(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        drawCircle(
            color = sealColor.copy(alpha = SEAL_CONTAINER_ALPHA),
            radius = radius,
            center = center,
        )
        drawCircle(
            color = sealColor,
            radius = radius - SEAL_RING_STROKE_DP.dp.toPx(),
            center = center,
            style = Stroke(width = SEAL_RING_STROKE_DP.dp.toPx()),
        )
        drawCircle(
            color = sealColor.copy(alpha = INNER_RING_ALPHA),
            radius = radius * INNER_RING_RATIO,
            center = center,
            style = Stroke(
                width = INNER_RING_STROKE_DP.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(OUTER_DASH_ON_PX, OUTER_DASH_OFF_PX),
                    0f,
                ),
            ),
        )

        val checkPath = Path().apply {
            moveTo(size.width * CHECK_START_X, size.height * CHECK_START_Y)
            lineTo(size.width * CHECK_MID_X, size.height * CHECK_MID_Y)
            lineTo(size.width * CHECK_END_X, size.height * CHECK_END_Y)
        }
        drawPath(
            path = checkPath,
            color = sealColor,
            style = Stroke(
                width = CHECKMARK_STROKE_DP.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

@Composable
private fun StampMetadataRow(
    label: String,
    value: String,
    valueTag: String,
    emphasize: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier
                .weight(1f)
                .testTag(valueTag),
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FirmaMono,
                fontWeight = if (emphasize) FontWeight.Medium else FontWeight.Normal,
            ),
            color = if (emphasize) colorScheme.onSurface else colorScheme.onSurfaceVariant,
            maxLines = if (emphasize) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
