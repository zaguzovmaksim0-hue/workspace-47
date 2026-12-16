package dev.junta.firmamobile.ui.documents

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress

private const val HALF_TURN = 180f

@Composable
internal fun DocumentShelves(open: (DocumentAction) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf<Int?>(null) }
    Text(
        stringResource(R.string.cobre_documents_tools),
        Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        color = JuntaInk,
    )
    Surface(
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 2.dp,
        color = Firma.surface,
        border = BorderStroke(1.dp, Firma.border),
    ) {
        Column {
            DocumentToolRegistry.groups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Firma.border)
                val active = expanded == index
                ShelfHeader(group, index, active) { expanded = if (active) null else index }
                if (active) ShelfActions(group.actions, open)
            }
        }
    }
}

@Composable
private fun ShelfHeader(group: DocumentGroup, index: Int, active: Boolean, toggle: () -> Unit) {
    val description = stringResource(if (active) R.string.dv_expanded else R.string.dv_collapsed)
    val angle by animateFloatAsState(
        targetValue = if (active) HALF_TURN else 0f,
        animationSpec = if (LocalReduceMotion.current) snap() else spring(stiffness = Spring.StiffnessMedium),
        label = "Document tools",
    )
    Surface(
        onClick = toggle,
        color = if (active) Firma.accentSoft else Firma.surface,
        contentColor = JuntaInk,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("dv-shelf-$index").cobrePress()
            .semantics {
                role = Role.Button
                stateDescription = description
            },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(group.icon), null,
                Modifier.size(40.dp).background(if (active) Firma.surface else Firma.elevated, CircleShape)
                    .padding(9.dp),
                tint = Firma.accentText,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(group.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(group.preview), style = MaterialTheme.typography.bodySmall, color = JuntaMutedInk)
            }
            Icon(painterResource(R.drawable.ic_ui_expand_more), null, Modifier.size(24.dp).rotate(angle))
        }
    }
}

@Composable
internal fun ShelfActions(actions: List<DocumentAction>, open: (DocumentAction) -> Unit) {
    actions.forEachIndexed { index, action ->
        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Firma.subtle)
        Surface(
            onClick = { open(action) },
            color = Firma.surface,
            contentColor = JuntaInk,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).cobrePress()
                .testTag("dv-${action.name}").semantics { role = Role.Button },
        ) {
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(action.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Icon(
                    painterResource(R.drawable.ic_ui_chevron_right), null,
                    Modifier.size(24.dp), tint = Firma.secondary,
                )
            }
        }
    }
}
