package dev.junta.firmamobile.ui.shell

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
import androidx.compose.material3.HorizontalDivider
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
import java.util.Locale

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
        val narrow = maxWidth < 342.dp * LocalDensity.current.fontScale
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
    val done = step < current
    val name = stringResource(step.title)
    val label = stringResource(R.string.v15_shell_step, step.ordinal + 1, name)
    val color = when {
        active -> Firma.accentText
        done -> Firma.statusText
        else -> Firma.secondary
    }
    Column(
        modifier.testTag("home-step-" + step.name)
            .clearAndSetSemantics { contentDescription = label; selected = active },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.heightIn(min = 32.dp).padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (done) {
                Icon(painterResource(R.drawable.ic_ui_check_circle), null, Modifier.size(18.dp), tint = color)
            } else {
                Text(
                    String.format(Locale.ROOT, "%02d", step.ordinal + 1),
                    color = color,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
            if (showTitle) {
                Text(
                    name,
                    modifier = Modifier.weight(1f, fill = false),
                    color = color,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(if (step > current) Firma.strong else color, CircleShape))
    }
}

/** The card is the cover, not a framed item nested inside another card. Its actions share one sheet. */
@Composable
internal fun HomePanel(identity: @Composable () -> Unit, content: @Composable () -> Unit) {
    val inShell = LocalShellSlots.current != null
    val shape = RoundedCornerShape(22.dp)
    val frame = if (!inShell) Modifier else {
        Modifier.fillMaxWidth().background(Firma.surface, shape).border(1.dp, Firma.border, shape)
    }
    val gutter = if (inShell) Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp) else Modifier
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
internal fun SavedCertificateShelf(state: CertificateUiState) {
    val saved = LocalSavedCertificates.current?.state ?: return
    val needsAttention = saved.error != null || saved.keyDeletionPending || saved.activeKey != null
    var expanded by remember(state) { mutableStateOf(false) }
    if (!needsAttention) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("shell-saved-certificates")
                .semantics { selected = expanded },
        ) {
            Icon(painterResource(R.drawable.ic_ui_certificate), null, Modifier.size(20.dp))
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
    val favorites = LocalFavorites.current
    if (favorites.isNotEmpty()) QuickRail(favorites)
    val remaining: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            if (timer != null) stringResource(R.string.v15_shell_remaining, timer)
            else stringResource(R.string.certificate_status_unlocked_copy),
            modifier = modifier.testTag("home-remaining"),
            color = Firma.secondary,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        )
    }
    val button = @Composable {
        TextButton(onClick = lock, modifier = Modifier.heightIn(min = 48.dp).testTag("home-lock")) {
            Icon(painterResource(R.drawable.ic_ui_lock), null, Modifier.size(18.dp))
            Text(stringResource(R.string.v15_shell_lock), Modifier.padding(start = 5.dp))
        }
    }
    HorizontalDivider(Modifier.padding(top = 10.dp), color = Firma.subtle)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        if (maxWidth < 246.dp * LocalDensity.current.fontScale) {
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
private fun QuickRail(favorites: List<ShellFavorite>) {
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
                    modifier = Modifier.heightIn(min = 48.dp).background(Firma.elevated, CircleShape)
                        .border(1.dp, Firma.border, CircleShape),
                ) {
                    Icon(painterResource(R.drawable.ic_ui_star), null, Modifier.size(16.dp), tint = Firma.accentText)
                    Text(favorite.label, Modifier.padding(start = 5.dp), color = JuntaInk)
                }
            }
        }
    }
}
