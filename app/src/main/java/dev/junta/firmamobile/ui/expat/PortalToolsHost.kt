package dev.junta.firmamobile.ui.expat

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaInk
import kotlinx.coroutines.launch

private class PortalToolState {
    var result by mutableStateOf<PortalReadResult?>(null)
    var reading by mutableStateOf(false)
    var language by mutableStateOf(GlossaryLanguage.EN)
}

private class PortalMenu(val copy: PortalCopy, val state: PortalToolState, val open: () -> Unit)

private val LocalPortalMenu = staticCompositionLocalOf<PortalMenu?> { null }

/** Scoped to one primary browser generation. Nothing is saved across recreation or navigation. */
@Composable
internal fun PortalToolsHost(
    primary: Boolean,
    epoch: Long,
    generation: Int,
    source: () -> PortalReadSource?,
    content: @Composable () -> Unit,
) {
    val copy = if (primary) rememberPortalCopy() else null
    val scope = rememberCoroutineScope()
    val state = remember(copy, epoch, generation) { PortalToolState() }
    val latest by rememberUpdatedState(state)
    val available by rememberUpdatedState(source)
    val menu = remember(state) {
        copy?.let {
            PortalMenu(copy, state) {
                if (latest === state && !state.reading) {
                    state.language = GlossaryLanguage.forDevice(copy.language)
                    state.result = PortalReadResult.Manual
                }
            }
        }
    }
    CompositionLocalProvider(LocalPortalMenu provides menu, content = content)
    val result = state.result
    if (copy != null && result != null) {
        val page = GlossaryPage(state.language, result) { language ->
            if (latest === state && state.result === result && !state.reading) {
                val tapped = available()
                if (tapped == null) {
                    state.result = PortalReadResult.Unavailable
                } else {
                    state.language = language
                    state.reading = true
                    state.result = null
                    scope.launch {
                        val ids = readAfterDismissal(copy.glossary, tapped) {
                            if (latest === state) available() else null
                        }
                        if (latest === state) {
                            state.reading = false
                            state.result = ids?.let(PortalReadResult::Matches) ?: PortalReadResult.Unavailable
                        }
                    }
                }
            }
        }
        ExpatGlossaryDialog(copy, page, onDismiss = { state.result = null })
    }
}

@Composable
internal fun PortalToolsMenu(onDismiss: () -> Unit) {
    val menu = LocalPortalMenu.current ?: return
    val title = if (menu.state.reading) PortalLabel.SCAN_BUSY else PortalLabel.TITLE
    DropdownMenuItem(
        text = {
            Text(
                AnnotatedString(menu.copy[title]), modifier = Modifier.fillMaxWidth(),
                color = JuntaInk, style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = {
            Icon(painterResource(R.drawable.ic_ui_globe), contentDescription = null,
                tint = JuntaInk, modifier = Modifier.size(20.dp))
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("expat-menu"),
        enabled = !menu.state.reading,
        onClick = { onDismiss(); menu.open() },
    )
}
