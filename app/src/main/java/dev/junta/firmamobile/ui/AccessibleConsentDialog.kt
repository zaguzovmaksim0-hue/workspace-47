package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

private const val LARGE_CONSENT_FONT_SCALE = 1.5f
private const val NARROW_CONSENT_WIDTH_DP = 360
private const val SHORT_CONSENT_HEIGHT_DP = 480

internal val ConsentPanelShape = RoundedCornerShape(30.dp)

@Composable
internal fun consentButtonColors() = ButtonDefaults.buttonColors(
    containerColor = Firma.keyOrange,
    contentColor = Firma.keyOrangeInk,
)

internal data class ConsentDialogLayout(
    val compact: Boolean,
    val scrollHeading: Boolean,
    val fillReviewWidth: Boolean,
) {
    init {
        require(!compact || scrollHeading) {
            "Compact consent layouts must scroll the heading with the review body."
        }
        require(!scrollHeading || fillReviewWidth) {
            "Scrolling consent headings must fill the review width."
        }
    }

    companion object {
        fun resolve(fontScale: Float, screenWidthDp: Int, screenHeightDp: Int): ConsentDialogLayout {
            val compact = fontScale >= LARGE_CONSENT_FONT_SCALE || screenWidthDp <= NARROW_CONSENT_WIDTH_DP
            val scrollHeading = compact || screenHeightDp <= SHORT_CONSENT_HEIGHT_DP
            return ConsentDialogLayout(
                compact = compact,
                scrollHeading = scrollHeading,
                fillReviewWidth = scrollHeading,
            )
        }
    }
}

@Composable
internal fun compactConsentLayout(): Boolean {
    val configuration = LocalConfiguration.current
    return ConsentDialogLayout.resolve(
        fontScale = LocalDensity.current.fontScale,
        screenWidthDp = configuration.screenWidthDp,
        screenHeightDp = configuration.screenHeightDp,
    ).compact
}

@Composable
internal fun consentActionModifier(modifier: Modifier = Modifier): Modifier =
    (if (compactConsentLayout()) modifier.fillMaxWidth() else modifier).heightIn(min = 48.dp)

/** Reserve the available button width instead of rounding intrinsic text width down. */
@Composable
internal fun ConsentActionLabel(text: String) {
    val compact = compactConsentLayout()
    Text(
        text,
        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
        textAlign = if (compact) TextAlign.Center else TextAlign.Unspecified,
        softWrap = true,
    )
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
    shape: Shape = ConsentPanelShape,
    containerColor: Color = JuntaPaper,
    tonalElevation: Dp = 0.dp,
    bodyModifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    // Short wide windows need scrolling review content, not taller stacked actions.
    val layout = ConsentDialogLayout.resolve(
        fontScale = LocalDensity.current.fontScale,
        screenWidthDp = configuration.screenWidthDp,
        screenHeightDp = configuration.screenHeightDp,
    )
    val compact = layout.compact
    val scrollHeading = layout.scrollHeading
    val headingContent: @Composable () -> Unit = {
        val headingModifier = if (scrollHeading) Modifier.fillMaxWidth() else Modifier
        Box(headingModifier.semantics { heading() }) { title() }
    }
    val reviewModifier = when {
        compact -> Modifier.fillMaxWidth()
        layout.fillReviewWidth -> bodyModifier.fillMaxWidth()
        else -> bodyModifier
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        properties = properties,
        shape = shape,
        containerColor = containerColor,
        titleContentColor = JuntaInk,
        textContentColor = JuntaInk,
        iconContentColor = Firma.accentText,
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
