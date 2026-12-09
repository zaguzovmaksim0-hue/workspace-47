package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

private const val LARGE_CONSENT_FONT_SCALE = 1.5f
private const val NARROW_CONSENT_WIDTH_DP = 360
private const val SHORT_CONSENT_HEIGHT_DP = 480

@Composable
internal fun compactConsentLayout(): Boolean =
    LocalDensity.current.fontScale >= LARGE_CONSENT_FONT_SCALE ||
        LocalConfiguration.current.screenWidthDp <= NARROW_CONSENT_WIDTH_DP

@Composable
internal fun consentActionModifier(modifier: Modifier = Modifier): Modifier =
    (if (compactConsentLayout()) modifier.fillMaxWidth() else modifier).heightIn(min = 48.dp)

/** Reserve the available button width instead of rounding intrinsic text width down. */
@Composable
internal fun ConsentActionLabel(text: String) {
    Text(text, modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center, softWrap = true)
}

@Composable
internal fun ConsentDialogActions(
    compact: Boolean,
    confirm: @Composable () -> Unit,
    dismiss: @Composable () -> Unit,
) {
    if (compact) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.End,
        ) {
            confirm()
            dismiss()
        }
    } else {
        confirm()
    }
}

/** Keep actions outside the scrolling review, including when a large heading needs several lines. */
@Suppress("LongParameterList")
@Composable
internal fun AccessibleConsentDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    icon: (@Composable () -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    bodyModifier: Modifier = Modifier,
) {
    val compact = compactConsentLayout()
    // Short wide windows need scrolling review content, not taller stacked actions.
    val scrollHeading = compact || LocalConfiguration.current.screenHeightDp <= SHORT_CONSENT_HEIGHT_DP
    val headingContent: @Composable () -> Unit = {
        val headingModifier = if (scrollHeading) Modifier.fillMaxWidth() else Modifier
        Box(headingModifier.semantics { heading() }) { title() }
    }
    val reviewModifier = when {
        compact -> Modifier.fillMaxWidth()
        scrollHeading -> bodyModifier.fillMaxWidth()
        else -> bodyModifier
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        properties = properties,
        shape = shape,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        icon = if (scrollHeading) null else icon,
        title = if (scrollHeading) null else headingContent,
        text = {
            Column(
                reviewModifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (scrollHeading) {
                    icon?.let { Box(Modifier.align(Alignment.CenterHorizontally)) { it() } }
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) { headingContent() }
                }
                text()
            }
        },
        confirmButton = {
            ConsentDialogActions(compact, confirmButton, dismissButton)
        },
        dismissButton = if (compact) null else dismissButton,
    )
}
