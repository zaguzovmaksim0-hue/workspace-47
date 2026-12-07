package dev.junta.firmamobile.ui

import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import dev.junta.firmamobile.R

@Composable
internal fun DesktopSiteMenuItem(desktopSite: Boolean, onToggle: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.browser_desktop_site)) },
        trailingIcon = { Checkbox(checked = desktopSite, onCheckedChange = null) },
        onClick = onToggle,
        modifier = Modifier.testTag("browser-desktop-site").semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(desktopSite)
        },
    )
}
