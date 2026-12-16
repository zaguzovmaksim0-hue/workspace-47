package dev.junta.firmamobile.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.savedCertificatesSection
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.cobrePress

private const val EXPANDED_ANGLE = 180f

internal enum class HomeStep(val title: Int) {
    File(R.string.v15_shell_step_file),
    Unlock(R.string.v15_shell_step_unlock),
    Ready(R.string.v15_shell_step_ready),
}

internal fun homeStep(state: CertificateUiState) = when (state) {
    CertificateUiState.LoadingReference, is CertificateUiState.NoCertificate -> HomeStep.File
    is CertificateUiState.Locked, is CertificateUiState.Unlocking -> HomeStep.Unlock
    is CertificateUiState.Unlocked -> HomeStep.Ready
}

@Composable
internal fun HomeStepper(state: CertificateUiState) {
    val current = homeStep(state)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("home-progress")) {
        val narrow = maxWidth < 300.dp * LocalDensity.current.fontScale
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (step in HomeStep.entries) {
                val weight = if (narrow && current == step) 2f else 1f
                StepIndicator(step, current, !narrow || step == current, Modifier.weight(weight))
            }
        }
    }
}

@Composable
private fun StepIndicator(step: HomeStep, current: HomeStep, showTitle: Boolean, modifier: Modifier) {
    val active = step == current
    val name = stringResource(step.title)
    val label = stringResource(R.string.v15_shell_step, step.ordinal + 1, name)
    val color = if (active) Firma.accentText else Firma.secondary
    Column(
        modifier.testTag("home-step-" + step.name)
            .clearAndSetSemantics { contentDescription = label; selected = active },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showTitle) {
            Text(
                name, modifier = Modifier.padding(bottom = 4.dp), color = color,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            )
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (active) Firma.accent else Firma.border, CircleShape))
    }
}

/** The card is the cover, not a framed item nested inside another card. Its actions share one sheet. */
@Composable
internal fun HomePanel(identity: @Composable () -> Unit, content: @Composable () -> Unit) {
    val inShell = LocalShellSlots.current != null
    val shape = RoundedCornerShape(26.dp)
    val frame = if (!inShell) Modifier else {
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Firma.elevated, Firma.surface)), shape)
            .border(1.dp, Firma.border, shape)
    }
    val gutter = if (inShell) Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp) else Modifier
    Column(frame.testTag("home-credential-sheet")) {
        identity()
        Column(gutter) { content() }
    }
}

@Composable
internal fun CertificateTools(state: CertificateUiState) {
    val tools = LocalShellSlots.current ?: return
    when (state) {
        is CertificateUiState.NoCertificate -> tools.dnie?.invoke()
        is CertificateUiState.Locked -> if (!state.revocationPending && state.choices.isEmpty()) {
            tools.certificateHealth?.invoke(state)
        }
        is CertificateUiState.Unlocked -> tools.certificateHealth?.invoke(state)
        else -> Unit
    }
}

@Composable
internal fun SavedCertificateShelf(state: CertificateUiState, onContinue: () -> Unit) {
    val saved = LocalSavedCertificates.current?.state ?: return
    val needsAttention = saved.error != null || saved.keyDeletionPending || saved.activeKey != null
    var expanded by remember(state) { mutableStateOf(false) }
    val showShortcuts = state is CertificateUiState.Unlocked ||
        (state is CertificateUiState.Locked && !state.revocationPending && state.choices.isEmpty())
    if (!needsAttention && showShortcuts) {
        HomeShortcuts(expanded, { expanded = !expanded }, onContinue)
    } else if (!needsAttention) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("shell-saved-certificates")
                .semantics { selected = expanded },
        ) {
            Image(painterResource(R.drawable.cobre_cards), null, Modifier.size(38.dp))
            Text(
                stringResource(R.string.v15_shell_other_certificates),
                Modifier.weight(1f).padding(horizontal = 10.dp),
                color = JuntaInk,
            )
            Icon(
                painterResource(R.drawable.ic_ui_expand_more), null,
                Modifier.rotate(if (expanded) EXPANDED_ANGLE else 0f),
            )
        }
    }
    if (expanded || needsAttention) {
        savedCertificatesSection(state)
    }
}

@Composable
internal fun SessionFooter(lock: () -> Unit) {
    val timer = LocalCountdown.current?.value
    val remaining: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (timer != null) {
                Icon(painterResource(R.drawable.ic_ui_history), null, Modifier.size(28.dp), tint = Firma.accentText)
            }
            val type = if (timer != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall
            Text(
                if (timer != null) stringResource(R.string.v15_shell_remaining, timer)
                else stringResource(R.string.certificate_status_unlocked_copy),
                modifier = Modifier.testTag("home-remaining"),
                color = JuntaInk,
                style = type.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
    val button = @Composable {
        TextButton(
            onClick = lock,
            modifier = Modifier.heightIn(min = 48.dp).cobrePress().testTag("home-lock")
                .background(Firma.recess, RoundedCornerShape(16.dp)),
        ) {
            Icon(painterResource(R.drawable.ic_ui_lock), null, Modifier.size(18.dp), tint = JuntaInk)
            Text(stringResource(R.string.v15_shell_lock), Modifier.padding(start = 5.dp), color = JuntaInk)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        if (maxWidth < 280.dp * LocalDensity.current.fontScale) {
            Column { remaining(Modifier); button() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                remaining(Modifier.weight(1f))
                button()
            }
        }
    }
}

@Composable
internal fun HomeFavorites() {
    val favorites = LocalFavorites.current
    if (favorites.isEmpty()) return
    val state = rememberLazyListState()
    val edge = Firma.surface
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            stringResource(R.string.v15_shell_favorites),
            Modifier.padding(bottom = 6.dp).semantics { heading() }, color = JuntaInk,
            style = MaterialTheme.typography.labelMedium,
        )
        LazyRow(
            state = state,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().testTag("home-quick-rail").drawWithContent {
                drawContent()
                if (state.canScrollForward) {
                    val width = 28.dp.toPx()
                    val start = size.width - width
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, edge), startX = start, endX = size.width),
                        topLeft = Offset(start, 0f), size = Size(width, size.height),
                    )
                }
            },
        ) {
            items(favorites) { favorite ->
                TextButton(
                    onClick = favorite.open,
                    modifier = Modifier.heightIn(min = 48.dp).cobrePress().background(Firma.elevated, CircleShape)
                        .border(1.dp, Firma.border, CircleShape),
                ) {
                    Icon(painterResource(R.drawable.ic_ui_star), null, Modifier.size(16.dp), tint = Firma.accentText)
                    Text(favorite.label, Modifier.padding(start = 5.dp), color = JuntaInk)
                }
            }
        }
    }
}
