package dev.junta.firmamobile.ui.dnie

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.JuntaToolTile
import dev.junta.firmamobile.ui.consentActionModifier

/** Optional home entry. A date check is deliberately not an identity or signing-key selection. */
@Composable
internal fun DnieCertificateEntry() {
    val activity = LocalActivity.current ?: return
    val scope = rememberCoroutineScope()
    var current by remember(activity) { mutableStateOf<DnieTapController?>(null) }
    val title = stringResource(R.string.dnie_nfc_title)
    JuntaToolTile(
        iconRes = R.drawable.ic_ui_certificate,
        title = title,
        caption = title,
        onClick = {
            if (current == null) current = DnieTapController(AndroidDnieTapReader(activity), scope)
        },
        modifier = Modifier.testTag("dnie-dates-entry"),
    )
    current?.let { controller ->
        DnieCertificateDialog(controller) { if (current === controller) current = null }
    }
}

@Composable
internal fun DnieCertificateDialog(controller: DnieTapController, onDismiss: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestDismiss by rememberUpdatedState(onDismiss)
    val dismiss = {
        if (controller.screen != DnieScreen.Closed) {
            controller.close()
            latestDismiss()
        }
    }
    DnieLifecycle(lifecycle, controller, dismiss)
    val screen = controller.screen
    if (screen == DnieScreen.Closed) return
    // MainActivity handles orientation changes itself; a pause or activity recreation is not guaranteed.
    val orientation = LocalConfiguration.current.orientation
    val startedIn = remember(controller) { orientation }
    if (orientation != startedIn) {
        SideEffect(dismiss)
        return
    }
    val terminal = screen is DnieScreen.Dates || screen is DnieScreen.Problem
    // Reset review scroll after the keypad disappears. Never save or restore the entry or tap.
    key(screen == DnieScreen.Enter) {
        AccessibleConsentDialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, dismissOnClickOutside = false),
            modifier = Modifier.testTag("dnie-check"),
            title = { Text(stringResource(R.string.dnie_nfc_title)) },
            text = {
                FilterObscuredTouches()
                DnieContents(screen, controller)
            },
            confirmButton = {
                if (screen == DnieScreen.Enter) {
                    Button(
                        onClick = {
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) controller.start()
                            else dismiss()
                        },
                        modifier = consentActionModifier(Modifier.testTag("dnie-read")),
                        enabled = controller.count == DnieTapController.LENGTH,
                    ) { ConsentActionLabel(stringResource(R.string.dnie_nfc_read)) }
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss, modifier = consentActionModifier(Modifier.testTag("dnie-close"))) {
                    val label = if (terminal) R.string.dnie_nfc_close else R.string.dnie_nfc_cancel
                    ConsentActionLabel(stringResource(label))
                }
            },
        )
    }
}

@Composable
private fun DnieLifecycle(lifecycle: Lifecycle, controller: DnieTapController, dismiss: () -> Unit) {
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_DESTROY) dismiss()
        }
        lifecycle.addObserver(observer)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) dismiss()
        onDispose {
            lifecycle.removeObserver(observer)
            controller.close()
        }
    }
}

@Composable
private fun DnieContents(screen: DnieScreen, controller: DnieTapController) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (screen) {
            DnieScreen.Enter -> {
                Text(stringResource(R.string.dnie_nfc_purpose))
                Text(stringResource(R.string.dnie_nfc_can_help), style = MaterialTheme.typography.titleMedium)
                DnieCanPad(controller)
            }
            DnieScreen.Waiting -> DnieMessage(R.string.dnie_nfc_waiting, "dnie-waiting")
            DnieScreen.Reading -> DnieMessage(R.string.dnie_nfc_reading, "dnie-reading")
            is DnieScreen.Dates -> DnieDateReview(screen.report)
            is DnieScreen.Problem -> DnieMessage(screen.reason.label(), "dnie-problem")
            DnieScreen.Closed -> Unit
        }
    }
}

@Composable
private fun DnieMessage(label: Int, tag: String) {
    Text(
        stringResource(label),
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun DnieProblem.label(): Int = when (this) {
    DnieProblem.DISABLED -> R.string.dnie_nfc_disabled
    DnieProblem.UNAVAILABLE -> R.string.dnie_nfc_unavailable
    DnieProblem.UNSUPPORTED -> R.string.dnie_nfc_unsupported
    DnieProblem.ACCESS -> R.string.dnie_nfc_access
    DnieProblem.INVALID -> R.string.dnie_nfc_invalid
    DnieProblem.LOST -> R.string.dnie_nfc_lost
    DnieProblem.TIMEOUT -> R.string.dnie_nfc_timeout
}
