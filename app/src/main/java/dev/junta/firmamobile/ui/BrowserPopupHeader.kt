// BrowserPopupHeader.kt
package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

private val CompactPopupWidth = 400.dp
private val PopupHeaderHorizontalPadding = 8.dp
private const val COMPACT_POPUP_FONT_SCALE = 1.5f
private const val WIDE_CLOSE_WIDTH_FRACTION = 0.55f

/** Only show a host supplied by the popup owner; a parent or guessed destination is not its identity. */
@Composable
internal fun BrowserPopupHeader(host: String? = null, onClose: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("browser-popup-header"),
        color = JuntaPaper,
        contentColor = JuntaInk,
        shadowElevation = 1.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val outerWidth = maxWidth
            val availableWidth = (outerWidth - PopupHeaderHorizontalPadding * 2).coerceAtLeast(0.dp)
            val contentModifier = Modifier.fillMaxWidth().padding(horizontal = PopupHeaderHorizontalPadding)
            val displayHost = ConsentDisplayText.host(host)
            if (outerWidth < CompactPopupWidth || LocalDensity.current.fontScale >= COMPACT_POPUP_FONT_SCALE) {
                Column(contentModifier) {
                    PopupIdentity(displayHost, Modifier.fillMaxWidth())
                    PopupCloseButton(onClose, Modifier.fillMaxWidth())
                }
            } else {
                Row(contentModifier, verticalAlignment = Alignment.CenterVertically) {
                    PopupIdentity(displayHost, Modifier.weight(1f))
                    PopupCloseButton(onClose, Modifier.width(availableWidth * WIDE_CLOSE_WIDTH_FRACTION))
                }
            }
        }
    }
}

@Composable
private fun PopupIdentity(host: String?, modifier: Modifier) {
    Column(modifier) {
        Text(
            stringResource(R.string.browser_popup_title),
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        host?.let {
            Text(it, Modifier.fillMaxWidth(), color = Firma.accentText, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PopupCloseButton(onClose: () -> Unit, modifier: Modifier) {
    TextButton(
        onClick = onClose,
        modifier = modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).testTag("browser-popup-close"),
    ) {
        // Use the same measured paragraph for rendering and accessibility layout inspection.
        Text(
            text = AnnotatedString(stringResource(R.string.browser_popup_close)),
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.End,
            softWrap = true,
        )
    }
}

/** The popup container owns top/cutout insets; descendants consume them once. */
internal fun Modifier.browserPopupSafeInsets(insets: WindowInsets): Modifier =
    windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
