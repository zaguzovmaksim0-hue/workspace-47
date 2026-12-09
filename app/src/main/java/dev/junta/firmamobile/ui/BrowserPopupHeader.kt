// BrowserPopupHeader.kt
package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

/** Only show a host supplied by the popup owner; a parent or guessed destination is not its identity. */
@Composable
internal fun BrowserPopupHeader(host: String? = null, onClose: () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth().testTag("browser-popup-header")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.browser_popup_title), style = MaterialTheme.typography.titleSmall)
                ConsentDisplayText.host(host)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(
                onClick = onClose,
                modifier = Modifier.weight(1.5f).heightIn(min = 48.dp).testTag("browser-popup-close"),
            ) { Text(stringResource(R.string.browser_popup_close), softWrap = true) }
        }
    }
}

/** The popup container owns top/cutout insets; descendants consume them once. */
internal fun Modifier.browserPopupSafeInsets(insets: WindowInsets): Modifier =
    windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
