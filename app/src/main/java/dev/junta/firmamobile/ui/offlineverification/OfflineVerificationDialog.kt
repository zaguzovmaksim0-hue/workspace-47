package dev.junta.firmamobile.ui.offlineverification

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.ui.ConsentDialogActions
import dev.junta.firmamobile.ui.JuntaIconBubble
import dev.junta.firmamobile.ui.JuntaTone
import dev.junta.firmamobile.ui.compactConsentLayout
import dev.junta.firmamobile.ui.consentActionModifier
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress

private const val COMPACT_HEIGHT_DP = 360

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
internal fun OfflineVerificationDialog(
    onTerminal: (LocalOutcome) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val terminal by rememberUpdatedState(onTerminal)
    val controller = remember(scope) { OfflineVerificationController(scope, onTerminal = { terminal(it) }) }
    val pickers = rememberOfflineVerificationPickers(controller)
    OfflineVerificationDialog(controller, pickers.cms, pickers.original, onDismiss)
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
internal fun OfflineVerificationDialog(
    controller: OfflineVerificationController,
    onPickCms: () -> Unit,
    onPickOriginal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    DisposableEffect(controller) { onDispose { controller.close() } }
    val close = { controller.close(); onDismiss() }
    val shortWindow = LocalConfiguration.current.screenHeightDp <= COMPACT_HEIGHT_DP
    val compact = compactConsentLayout() || shortWindow
    val hasResult = state.outcome != null || state.document != null
    val confirm: @Composable () -> Unit = {
        if (hasResult) {
            OfflineVerificationClose(
                close,
                state.outcome != OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED && !state.needsOriginalRemoval,
                compact,
            )
        } else {
            Button(
                onClick = controller::verify,
                enabled = state.canVerify,
                colors = verificationButtonColors(),
                modifier = offlineActionModifier("offline-verification-verify", compact),
            ) { OfflineActionLabel(R.string.offline_verification_verify, compact) }
        }
    }
    val dismiss: @Composable () -> Unit = {
        if (!hasResult) OfflineVerificationClose(close, false, compact)
    }
    val content: @Composable () -> Unit = {
        OfflineVerificationContent(state, controller, onPickCms, onPickOriginal)
    }
    val properties = DialogProperties(
        securePolicy = SecureFlagPolicy.SecureOn,
        // Avoid unnecessary wrapping that consumes the short landscape viewport.
        usePlatformDefaultWidth = !shortWindow,
    )
    if (compact) {
        CompactOfflineVerificationDialog(close, properties, content, confirm, dismiss)
    } else {
        AlertDialog(
            modifier = Modifier.testTag("offline-verification-dialog"),
            onDismissRequest = close,
            properties = properties,
            containerColor = Firma.surface,
            shape = RoundedCornerShape(28.dp),
            icon = { JuntaIconBubble(iconRes = R.drawable.ic_ui_v15_doc_verify, tone = JuntaTone.MINT) },
            title = { OfflineVerificationTitle() },
            text = content,
            confirmButton = confirm,
            dismissButton = dismiss,
        )
    }
}

// The content already owns its scroll state. Weight only bounds that viewport;
// title and both actions stay outside it, even in a short landscape window.
@Composable
private fun CompactOfflineVerificationDialog(
    close: () -> Unit,
    properties: DialogProperties,
    content: @Composable () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = properties) {
        Surface(
            modifier = Modifier
                .padding(horizontal = if (properties.usePlatformDefaultWidth) 0.dp else 12.dp)
                .fillMaxWidth()
                .testTag("offline-verification-dialog"),
            shape = RoundedCornerShape(24.dp),
            color = Firma.surface,
            contentColor = JuntaInk,
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    JuntaIconBubble(iconRes = R.drawable.ic_ui_v15_doc_verify, tone = JuntaTone.MINT)
                    ProvideTextStyle(MaterialTheme.typography.titleMedium) {
                        OfflineVerificationTitle(Modifier.weight(1f).padding(start = 8.dp))
                    }
                }
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    CompositionLocalProvider(LocalContentColor provides JuntaMutedInk) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
                    }
                }
                ConsentDialogActions(true, confirm, dismiss)
            }
        }
    }
}

@Composable
private fun OfflineVerificationTitle(modifier: Modifier = Modifier) {
    Text(
        text = AnnotatedString(stringResource(R.string.signature_verification_title)),
        color = JuntaInk,
        textAlign = TextAlign.Center,
        modifier = modifier.testTag("offline-verification-title").semantics { heading() },
    )
}

@Composable
private fun OfflineVerificationClose(close: () -> Unit, primary: Boolean, compact: Boolean) {
    val modifier = offlineActionModifier("offline-verification-close", compact)
    if (primary) {
        Button(onClick = close, colors = verificationButtonColors(), modifier = modifier) {
            OfflineActionLabel(R.string.offline_verification_close, compact)
        }
    } else {
        TextButton(onClick = close, modifier = modifier) {
            OfflineActionLabel(R.string.offline_verification_close, compact)
        }
    }
}

@Composable
private fun offlineActionModifier(tag: String, compact: Boolean): Modifier =
    consentActionModifier(if (compact) Modifier.fillMaxWidth().testTag(tag) else Modifier.testTag(tag)).cobrePress()

@Composable
internal fun verificationButtonColors() = ButtonDefaults.buttonColors(
    containerColor = Firma.keyOrange,
    contentColor = Firma.keyOrangeInk,
)

@Composable
private fun OfflineActionLabel(label: Int, compact: Boolean) {
    Text(
        text = AnnotatedString(stringResource(label)),
        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}

internal fun offlineVerificationStageRes(state: OfflineVerificationState): Int = when {
    state.busy -> R.string.offline_verification_progress
    state.picking != null -> R.string.wave20_offline_picking
    state.outcome == OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED -> R.string.wave20_offline_need_original
    state.outcome != null || state.document != null -> R.string.wave20_offline_result_ready
    state.cmsSelected -> R.string.wave20_offline_ready
    else -> R.string.wave20_offline_choose_document
}

@Composable
internal fun OfflineVerificationStage(state: OfflineVerificationState) {
    Text(
        text = stringResource(offlineVerificationStageRes(state)),
        style = MaterialTheme.typography.titleSmall,
        color = JuntaInk,
        modifier = Modifier
            .testTag(if (state.busy) "offline-verification-progress" else "offline-verification-stage")
            .semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
    )
}
