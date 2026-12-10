package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

@Composable
internal fun DesktopSiteMenuItem(desktopSite: Boolean, onToggle: () -> Unit) {
    val state = stringResource(
        if (desktopSite) R.string.wave13_dialogs_desktop_on else R.string.wave13_dialogs_desktop_off,
    )
    DropdownMenuItem(
        text = {
            Column {
                Text(stringResource(R.string.browser_desktop_site))
                Text(
                    state, modifier = Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingIcon = { Checkbox(checked = desktopSite, onCheckedChange = null) },
        onClick = onToggle,
        modifier = Modifier.heightIn(min = 48.dp).testTag("browser-desktop-site").semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(desktopSite)
            stateDescription = state
        },
    )
}

@Composable
internal fun DesktopSiteReloadDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.wave15_desktop_reload_title)) },
        text = { Text(stringResource(R.string.wave15_desktop_reload_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = consentActionModifier()) {
                ConsentActionLabel(stringResource(R.string.browser_action_reload))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = consentActionModifier()) {
                ConsentActionLabel(stringResource(R.string.cancel))
            }
        },
    )
}
