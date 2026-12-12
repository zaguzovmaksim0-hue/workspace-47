package dev.junta.firmamobile.ui.expat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTealDark
import dev.junta.firmamobile.ui.troubleshooter.PortalAdvice
import dev.junta.firmamobile.ui.troubleshooter.PortalGuideDialog
import dev.junta.firmamobile.ui.troubleshooter.PortalGuideState
import kotlinx.coroutines.launch

private class ToolPlacement {
    var belowToolbar by mutableStateOf(false)
}

private class PortalToolState(val placement: ToolPlacement) {
    var result by mutableStateOf<PortalReadResult?>(null)
    var reading by mutableStateOf(false)
    var language by mutableStateOf(GlossaryLanguage.EN)
    val guide = PortalGuideState()
    val canOpen: Boolean get() = !reading && result == null && guide.step == null
}

private class PortalMenu(
    val copy: PortalCopy,
    val state: PortalToolState,
    val advice: () -> PortalAdvice,
    val current: () -> Boolean,
) {
    fun openGlossary() {
        if (current() && state.canOpen) {
            state.language = GlossaryLanguage.forDevice(copy.language)
            state.result = PortalReadResult.Manual
        }
    }

    fun openHelp(suggest: Boolean = false) {
        if (!current() || !state.canOpen) return
        if (suggest) advice().signal.suggestion?.let(state.guide::show) else state.guide.show()
    }
}

private val LocalPortalMenu = staticCompositionLocalOf<PortalMenu?> { null }

/** Scoped to one primary browser generation. Nothing is saved across recreation or navigation. */
@Composable
internal fun PortalToolsHost(
    window: PortalToolsWindow,
    source: () -> PortalReadSource?,
    advice: PortalAdvice = PortalAdvice(),
    content: @Composable () -> Unit,
) {
    val copy = if (window.primary) rememberPortalCopy() else null
    val scope = rememberCoroutineScope()
    val placement = remember { ToolPlacement() }
    val state = remember(copy, window) { PortalToolState(placement) }
    val latest by rememberUpdatedState(state)
    val available by rememberUpdatedState(source)
    val hint by rememberUpdatedState(advice)
    val menu = remember(state) {
        copy?.let {
            PortalMenu(copy, state, advice = {
                if (latest === state && !state.reading) hint else PortalAdvice()
            }, current = { latest === state })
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
internal fun PortalToolButton(onChangeCertificate: () -> Unit) {
    val menu = LocalPortalMenu.current ?: return
    // The weighted host is measured after the fixed buttons. Keep its padding plus
    // at least 72 dp of text; never shrink a touch target to make the tools fit.
    val placement = menu.state.placement
    BoxWithConstraints {
        val below = maxWidth < 48.dp + 8.dp + 72.dp
        SideEffect { placement.belowToolbar = below }
        if (!below && !placement.belowToolbar) PortalToolAnchor(menu)
    }
    PortalHelpSurface(onChangeCertificate)
}

@Composable
private fun PortalToolAnchor(menu: PortalMenu) {
    var expanded by remember(menu) { mutableStateOf(false) }
    val title = menu.copy[PortalLabel.TITLE] + ", " + menu.copy[PortalLabel.HELP]
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = menu.state.canOpen,
            modifier = Modifier.size(48.dp).testTag("portal-tools"),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ui_globe), contentDescription = title,
                tint = JuntaTealDark, modifier = Modifier.size(24.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 232.dp, max = 280.dp),
            containerColor = JuntaPaperElevated,
        ) {
            PortalToolsMenu { expanded = false }
        }
    }
}

@Composable
internal fun PortalToolsMenu(onDismiss: () -> Unit) {
    val menu = LocalPortalMenu.current ?: return
    val title = if (menu.state.reading) PortalLabel.SCAN_BUSY else PortalLabel.TITLE
    PortalMenuAction(
        menu.copy[title], R.drawable.ic_ui_globe, "expat-menu", menu.state.canOpen,
    ) {
        onDismiss()
        menu.openGlossary()
    }
    PortalMenuAction(
        menu.copy[PortalLabel.HELP], R.drawable.ic_ui_info, "portal-help-menu", menu.state.canOpen,
    ) {
        onDismiss()
        menu.openHelp()
    }
}

@Composable
internal fun PortalHelpShortcut() {
    val menu = LocalPortalMenu.current ?: return
    val below = menu.state.placement.belowToolbar
    val suggest = menu.advice().signal.suggestion != null
    if (!below && !suggest) return
    // The existing status slot participates in the page column, never overlays the WebView.
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (below) PortalToolAnchor(menu)
        if (suggest) {
            TextButton(
                onClick = { menu.openHelp(suggest = true) },
                enabled = menu.state.canOpen,
                modifier = Modifier.heightIn(min = 48.dp).testTag("portal-help-shortcut"),
            ) {
                Text(menu.copy[PortalLabel.HELP], softWrap = true)
            }
        }
    }
}

@Composable
internal fun PortalHelpSurface(onChangeCertificate: () -> Unit) {
    val menu = LocalPortalMenu.current ?: return
    PortalGuideDialog(menu.copy, menu.state.guide, menu.advice, onChangeCertificate)
}

@Composable
private fun PortalMenuAction(title: String, icon: Int, tag: String, enabled: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                AnnotatedString(title), modifier = Modifier.fillMaxWidth(),
                color = JuntaInk, style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = {
            Icon(painterResource(icon), contentDescription = null, tint = JuntaInk, modifier = Modifier.size(20.dp))
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
        enabled = enabled,
        onClick = onClick,
    )
}
