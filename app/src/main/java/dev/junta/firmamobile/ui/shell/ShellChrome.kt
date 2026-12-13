package dev.junta.firmamobile.ui.shell

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.FirmaMark
import dev.junta.firmamobile.ui.homeStatus
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk

private const val ACTIVE_SCALE = 1.08f
private const val LARGE_TEXT = 1.3f

@Composable
private fun Modifier.floatingPlate(radius: Dp, depth: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return padding(horizontal = 10.dp, vertical = 6.dp)
        .shadow(depth, shape)
        .background(Firma.surface, shape)
        .border(1.dp, Firma.border, shape)
}

@Composable
internal fun ShellHeader(state: FirmaShellState, controls: ShellControls) {
    BoxWithConstraints(Modifier.fillMaxWidth().floatingPlate(22.dp, 4.dp).padding(6.dp)) {
        val large = maxWidth < 280.dp * LocalDensity.current.fontScale
        if (large) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FirmaMark(36.dp)
                    ShellTitle()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SessionStatus(state.certificate, Modifier.weight(1f))
                    HeaderActions(controls)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FirmaMark(36.dp)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    ShellTitle()
                    SessionStatus(state.certificate, Modifier)
                }
                HeaderActions(controls)
            }
        }
    }
}

@Composable
private fun ShellTitle() {
    Text(
        stringResource(R.string.app_name),
        Modifier.testTag("jfm-brand-title").semantics { heading() },
        color = JuntaInk,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    )
}

@Composable
private fun SessionStatus(state: CertificateUiState, modifier: Modifier) {
    val ready = state is CertificateUiState.Unlocked
    val timer = LocalCountdown.current?.value
    val status = stringResource(homeStatus(state).first)
    // The clock isn't a live region: announcing every tick would interrupt screen reader users.
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(if (ready) Firma.led else Firma.muted, CircleShape))
        val textColor = if (ready) Firma.statusText else Firma.muted
        val type = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
        val statusLabel: @Composable (Modifier) -> Unit = { label ->
            Text(
                status,
                label.testTag("shell-status").semantics { liveRegion = LiveRegionMode.Polite },
                style = type, color = textColor,
            )
        }
        if (ready && timer != null && LocalDensity.current.fontScale >= LARGE_TEXT) {
            Column(Modifier.weight(1f)) {
                statusLabel(Modifier)
                Text(timer, Modifier.testTag("shell-timer"), style = type, color = textColor)
            }
        } else {
            statusLabel(Modifier.weight(1f, fill = false))
            if (ready && timer != null) {
                Text(timer, Modifier.testTag("shell-timer"), style = type, color = textColor)
            }
        }
    }
}

@Composable
private fun HeaderActions(controls: ShellControls) {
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

/** Leave the full target available while the visible key measures only 40dp. */
@Composable
private fun HeaderKey(tag: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    val colors = listOf(Firma.surface, Firma.elevated)
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
        Box(
            Modifier.size(40.dp).background(Brush.verticalGradient(colors), shape).border(1.dp, Firma.strong, shape),
            contentAlignment = Alignment.Center,
        ) { icon() }
    }
}

@Composable
private fun ThemeIcon(dark: Boolean, label: String) {
    val icon = if (dark) R.drawable.ic_ui_v15_shell_sun else R.drawable.ic_ui_v15_shell_moon
    Icon(painterResource(icon), label, tint = Firma.accentText)
}

@Composable
internal fun ShellDock(current: FirmaTab, onNavigate: (FirmaTab) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().floatingPlate(26.dp, 9.dp).padding(6.dp)) {
        val showTitle = maxWidth >= 322.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().selectableGroup().testTag("shell-dock")) {
            for (tab in FirmaTab.entries) {
                DockTab(tab, current == tab, showTitle, Modifier.weight(1f)) { onNavigate(tab) }
            }
        }
    }
}

@Composable
private fun DockTab(tab: FirmaTab, selected: Boolean, showTitle: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val color = if (selected) Firma.accentText else Firma.muted
    val title = stringResource(tab.title)
    val scale by animateFloatAsState(
        if (selected) ACTIVE_SCALE else 1f,
        animationSpec = if (LocalReduceMotion.current) snap() else spring(stiffness = Spring.StiffnessMedium),
        label = "active-tab",
    )
    val pill = if (selected) {
        Modifier.background(Brush.verticalGradient(listOf(Firma.accentSoft, Firma.elevated)), shape)
            .border(1.dp, Firma.accentText, shape)
    } else Modifier
    Column(
        modifier.padding(horizontal = 1.dp).heightIn(min = 54.dp)
            .then(pill).clip(shape).testTag("shell-tab-" + tab.name)
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(tab.icon), if (showTitle) null else title,
            Modifier.size(22.dp).graphicsLayer { scaleX = scale; scaleY = scale },
            tint = color,
        )
        if (showTitle) Text(
            title, color = color, style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
