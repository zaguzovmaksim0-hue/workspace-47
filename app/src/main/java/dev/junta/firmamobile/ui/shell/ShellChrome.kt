package dev.junta.firmamobile.ui.shell

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.FirmaLedState
import dev.junta.firmamobile.ui.FirmaMark
import dev.junta.firmamobile.ui.homeStatus
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.FirmaChrome
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.cobrePress

private const val ACTIVE_SCALE = 1.08f
private const val ACTION_COUNT = 3
private const val DOCK_RIM = 0.16f

@Composable
internal fun ShellHeader(state: FirmaShellState, controls: ShellControls) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = FirmaChrome.gutter, vertical = 6.dp),
    ) {
        val large = needsSecondRow(constraints.maxWidth, state)
        if (large) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FirmaMark(FirmaChrome.mark)
                    ShellTitle()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SessionStatus(state.certificate, Modifier.weight(1f))
                    HeaderActions(controls)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FirmaMark(FirmaChrome.mark)
                Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                    ShellTitle()
                    SessionStatus(state.certificate, Modifier)
                }
                HeaderActions(controls)
            }
        }
    }
}

/** Reserve a complete time string so the controls never jump as an hour rolls over. */
@Composable
private fun needsSecondRow(width: Int, state: FirmaShellState): Boolean {
    val measurer = rememberTextMeasurer()
    val title = measurer.measure(stringResource(R.string.app_name), FirmaChrome.masthead, softWrap = false)
    val label = stringResource(homeStatus(state.certificate).first)
    val status = measurer.measure(label, FirmaChrome.caption, softWrap = false)
    val reserveClock = state.certificate is CertificateUiState.Unlocked && state.expiresAt != null
    val clock = if (reserveClock) {
        measurer.measure("00:00:00", FirmaChrome.caption, softWrap = false).size.width
    } else 0
    return with(LocalDensity.current) {
        val controls = FirmaChrome.touch.roundToPx() * ACTION_COUNT
        val stamp = FirmaChrome.mark.roundToPx() + 10.dp.roundToPx() + 8.dp.roundToPx()
        val spacing = if (reserveClock) 5.dp else 0.dp
        val line = maxOf(title.size.width, status.size.width + clock + spacing.roundToPx())
        line + controls + stamp > width
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ShellTitle() {
    Text(
        stringResource(R.string.app_name),
        Modifier.testTag("jfm-brand-title").semantics {
            testTagsAsResourceId = true
            heading()
        },
        color = JuntaInk,
        style = FirmaChrome.masthead,
    )
}

@Composable
private fun SessionStatus(state: CertificateUiState, modifier: Modifier) {
    val (label, light) = homeStatus(state)
    val timer = LocalCountdown.current?.value.takeIf { state is CertificateUiState.Unlocked }
    val status = stringResource(label)
    val textColor = when (light) {
        FirmaLedState.WARN -> Firma.cautionInk
        FirmaLedState.ALERT -> androidx.compose.material3.MaterialTheme.colorScheme.error
        else -> Firma.muted
    }
    val type = FirmaChrome.caption
    // Only state changes should interrupt a screen reader. A clock tick is never a live announcement.
    val statusLabel: @Composable () -> Unit = {
        Text(
            status, Modifier.testTag("shell-status").semantics { liveRegion = LiveRegionMode.Polite },
            style = type, color = textColor,
        )
    }
    val timeLabel: @Composable () -> Unit = {
        if (timer != null) {
            Text(timer, Modifier.testTag("shell-timer"), style = type, color = textColor)
        }
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val measurer = rememberTextMeasurer()
            val labelWidth = measurer.measure(status, type, softWrap = false).size.width
            val clockWidth = measurer.measure("00:00:00", type, softWrap = false).size.width
            val gap = with(LocalDensity.current) { 5.dp.roundToPx() }
            if (timer != null && labelWidth + clockWidth + gap > constraints.maxWidth) {
                Column {
                    statusLabel()
                    timeLabel()
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    statusLabel()
                    timeLabel()
                }
            }
        }
    }
}

@Composable
private fun HeaderActions(controls: ShellControls) {
    // A single action tray, not three raised buttons competing with the page's primary action.
    Row(verticalAlignment = Alignment.CenterVertically) {
        val target = if (controls.dark) R.string.v15_shell_light else R.string.v15_shell_dark
        HeaderKey("shell-theme", controls::flipTheme) {
            val label = stringResource(target)
            if (LocalReduceMotion.current) ThemeIcon(controls.dark, label) else {
                Crossfade(controls.dark, animationSpec = spring(stiffness = Spring.StiffnessMedium), label = "theme") {
                    ThemeIcon(it, label)
                }
            }
        }
        HeaderKey("shell-language", { controls.setSheet(ShellSheet.Language) }) {
            Icon(
                painterResource(R.drawable.ic_ui_v15_shell_language), stringResource(R.string.v15_shell_language),
                tint = JuntaInk,
            )
        }
        HeaderKey("shell-settings", { controls.setSheet(ShellSheet.Settings) }) {
            Icon(
                painterResource(R.drawable.ic_ui_v15_shell_settings), stringResource(R.string.v15_shell_settings),
                tint = JuntaInk,
            )
        }
    }
}

@Composable
private fun HeaderKey(tag: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val plate = if (tag == "shell-settings") {
        Modifier.shadow(3.dp, CircleShape).background(Firma.surface, CircleShape)
            .border(1.dp, Firma.border, CircleShape)
    } else Modifier
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(FirmaChrome.touch).testTag(tag).cobrePress().then(plate),
        content = icon,
    )
}

@Composable
private fun ThemeIcon(dark: Boolean, label: String) {
    val icon = if (dark) R.drawable.ic_ui_v15_shell_sun else R.drawable.ic_ui_v15_shell_moon
    Icon(painterResource(icon), label, tint = Firma.accentText)
}

@Composable
internal fun ShellDock(current: FirmaTab, onNavigate: (FirmaTab) -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            .shadow(10.dp, FirmaChrome.dock)
            .background(Brush.verticalGradient(listOf(Firma.keyGraphite, Firma.keyGraphiteDepth)))
            .border(1.dp, Color.White.copy(alpha = DOCK_RIM), FirmaChrome.dock)
            .padding(6.dp),
    ) {
        val columns = measuredDockColumns(constraints.maxWidth)
        val haptics = LocalHapticFeedback.current
        val quiet = LocalReduceMotion.current
        Row(Modifier.fillMaxWidth().dockIndicator(current, columns).selectableGroup().testTag("shell-dock")) {
            for (tab in FirmaTab.entries) {
                val weight = columns?.get(tab.ordinal)?.toFloat() ?: 1f
                DockTab(tab, current == tab, columns != null, Modifier.weight(weight)) {
                    if (current != tab && !quiet) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onNavigate(tab)
                }
            }
        }
    }
}

@Composable
private fun measuredDockColumns(width: Int): List<Int>? {
    val density = LocalDensity.current
    val touch = with(density) { FirmaChrome.touch.roundToPx() }
    val air = with(density) { 10.dp.roundToPx() }
    val measurer = rememberTextMeasurer()
    val style = FirmaChrome.tabLabel
    val minimums = FirmaTab.entries.map { tab ->
        val label = measurer.measure(stringResource(tab.title), style, softWrap = false, maxLines = 1)
        maxOf(touch, label.size.width + air)
    }
    return dockColumns(width, minimums)
}

@Composable
private fun DockTab(tab: FirmaTab, selected: Boolean, showTitle: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = FirmaChrome.tab
    val color = if (selected) Firma.keyOrangeInk else Firma.keyGraphiteInk
    val title = stringResource(tab.title)
    val scale = if (LocalReduceMotion.current) null else animateFloatAsState(
        if (selected) ACTIVE_SCALE else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "active-tab",
    )
    Column(
        modifier.heightIn(min = if (showTitle) 58.dp else 50.dp)
            .clip(shape).testTag("shell-tab-" + tab.name).cobrePress()
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(tab.icon), if (showTitle) null else title,
            Modifier.size(if (showTitle) 22.dp else 26.dp).graphicsLayer {
                scaleX = scale?.value ?: 1f
                scaleY = scaleX
            },
            tint = color,
        )
        if (showTitle) Text(title, color = color, style = FirmaChrome.tabLabel, maxLines = 1)
    }
}
