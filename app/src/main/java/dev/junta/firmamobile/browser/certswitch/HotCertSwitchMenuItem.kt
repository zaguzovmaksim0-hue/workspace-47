package dev.junta.firmamobile.browser.certswitch

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

@Composable
internal fun HotCertSwitchMenuItem(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val action = if (busy) R.string.v15_portal_switch_busy else R.string.v15_portal_switch
    DropdownMenuItem(
        text = { Text(stringResource(action)) },
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = Modifier.heightIn(min = 48.dp).testTag("browser-hot-cert-switch-menu-item"),
    )
}
